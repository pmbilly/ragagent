package com.ragagent.auth.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.apikey.service.ApiKeyAdminAdapter;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.service.TenantMemberService;
import com.ragagent.auth.service.TenantService;
import com.ragagent.auth.service.UserService;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorCode;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantRole;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * POST /tenants 创建租户协作者（自 {@link TenantCatalogController} 拆出）：自助/超管双路径、配额预检与
 * TOCTOU 复检、owner 引导与 tenantless 回填、auto_create_api_key 兼容。
 * 持门面回引取各 service 依赖（可变面归门面）。
 */
final class TenantCreationService {

    private static final Logger log = LoggerFactory.getLogger(TenantCreationService.class);

    private final TenantService tenantService;
    private final TenantMemberService memberService;
    private final UserService userService;
    private final SystemSettingGateway systemSettingService;
    private final ApiKeyAdminAdapter apiKeyAdmin;
    private final TenantProperties tenantProperties;
    private final ObjectMapper springMapper;

    TenantCreationService(TenantService tenantService,
                    TenantMemberService memberService,
                    UserService userService,
                    SystemSettingGateway systemSettingService,
                    ApiKeyAdminAdapter apiKeyAdmin,
                    TenantProperties tenantProperties,
                    ObjectMapper springMapper) {
        this.tenantService = tenantService;
        this.memberService = memberService;
        this.userService = userService;
        this.systemSettingService = systemSettingService;
        this.apiKeyAdmin = apiKeyAdmin;
        this.tenantProperties = tenantProperties;
        this.springMapper = springMapper;
    }

    /** 每用户可拥有的租户数默认上限。 */
    private static final int DEFAULT_MAX_OWNED_PER_USER = 10;

    // ── POST /tenants ───────────────────────────────────────────────────────

    public ResponseEntity<?> createTenant(
            @RequestBody(required = false) String rawBody) {
        User caller = userService.getCurrentUser();
        if (caller == null) {
            throw new BizException(AppError.unauthorized("authentication required"));
        }
        TenantAPIKeyScope scope = APIKeyScopeContext.current();
        boolean platformCaller = scope != null && scope.isPlatform();
        boolean catalogManager = caller.isCanAccessAllTenants() || platformCaller;

        // 部署级自助开关（三层解析：以 config 为底，SystemSettingGateway 再叠 DB/env）
        if (!catalogManager && !systemSettingService.getBool(
                "tenant.self_service_creation_enabled",
                "RAGAGENT_TENANT_SELF_SERVICE_CREATION_ENABLED",
                tenantProperties.isSelfServiceCreationEnabled())) {
            throw new BizException(new AppError(
                    ErrorCode.TENANT_CREATION_DISABLED.value(),
                    "self-service workspace creation is disabled; join a workspace by invitation",
                    null, 403));
        }

        TenantRowView tenantData;
        if (catalogManager) {
            // 超管/平台 Key：全字段兼容路径（整实体绑定）
            tenantData = TenantRequestValidator.bindBody(rawBody, TenantRowView.class, "Invalid request parameters");
            if (tenantData == null) {
                tenantData = new TenantRowView(); // body "null" → 零值对象
            }
            tenantData.setId(null); // 主键恒由 DB 生成
        } else {
            CreateTenantRequest req = TenantRequestValidator.bindBody(rawBody, CreateTenantRequest.class,
                    "Invalid request parameters");
            List<String> bindingErrors = validateCreateBinding(req);
            if (!bindingErrors.isEmpty()) {
                throw TenantRequestValidator.invalidParams("Invalid request parameters", String.join("\n", bindingErrors));
            }
            // 配额预检：cap>0 且 owner 计数 ≥ cap → 429
            int cap = resolveMaxOwnedTenantsPerUser();
            if (cap > 0) {
                int owned = 0;
                for (TenantMember m : memberService.listByUser(caller.getId())) {
                    if (m != null && TenantRole.OWNER.value().equals(m.getRole())) {
                        owned++;
                    }
                }
                if (owned >= cap) {
                    throw quotaExceeded();
                }
            }
            tenantData = new TenantRowView();
            tenantData.setName(TenantRequestValidator.trimGo(req.name()));
            tenantData.setDescription(TenantRequestValidator.trimGo(req.description()));
        }

        // 默认配额：StorageQuota≤0 → settings 的 GB 值（≤0 再回 10）
        if (tenantData.getStorageQuota() == null || tenantData.getStorageQuota() <= 0) {
            long gb = systemSettingService.getInt(
                    "tenant.default_storage_quota_gb",
                    "RAGAGENT_TENANT_DEFAULT_STORAGE_QUOTA_GB",
                    10);
            if (gb <= 0) {
                gb = 10;
            }
            tenantData.setStorageQuota(gb * 1024 * 1024 * 1024);
        }

        TenantRowView created;
        try {
            created = tenantService.createTenant(tenantData);
        } catch (IllegalArgumentException e) {
            // service 的非 AppError 错误（如空名）→ 500
            throw new BizException(AppError.internal("Failed to create workspace")
                    .withDetails(e.getMessage()));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BizException(AppError.internal("Failed to create workspace")
                    .withDetails(e.getMessage()));
        }

        // Owner 引导：失败回滚租户。平台 Key 不建成员。
        if (!platformCaller) {
            try {
                memberService.ensureOwner(caller.getId(), created.getId());
            } catch (RuntimeException e) {
                tenantService.deleteTenant(created.getId());
                throw new BizException(AppError.internal("Failed to finalise workspace ownership")
                        .withDetails(e.getMessage()));
            }
            // TOCTOU 复检：提交后再数一遍，超帽回滚（cap<=0 表示不限帽，不触发）
            if (!caller.isCanAccessAllTenants()) {
                int cap = resolveMaxOwnedTenantsPerUser();
                int ownedNow = cap > 0 ? countOwnedTenants(caller.getId()) : 0;
                if (ownedNow > cap) {
                    memberService.removeMember(caller.getId(), created.getId());
                    tenantService.deleteTenant(created.getId());
                    throw quotaExceeded();
                }
            }
        }

        // tenantless 用户首个空间回填：失败回滚成员+租户
        if (caller.getTenantId() == 0 && !platformCaller) {
            caller.setTenantId(created.getId());
            try {
                userService.updateUser(caller);
            } catch (RuntimeException e) {
                if (!platformCaller) {
                    try {
                        memberService.removeMember(caller.getId(), created.getId());
                    } catch (RuntimeException ignored) {
                        // 尽力回滚
                    }
                }
                tenantService.deleteTenant(created.getId());
                throw new BizException(AppError.internal("Failed to finalise default workspace")
                        .withDetails(e.getMessage()));
            }
        }

        // auto_create_api_key 兼容路径：失败不拖垮创建
        Object data = created;
        if (!platformCaller && systemSettingService.getBool(
                "tenant.auto_create_api_key", "RAGAGENT_TENANT_AUTO_CREATE_API_KEY", false)) {
            try {
                // 走管理口 ✓
                String token = apiKeyAdmin.createDefaultTenantKey(created.getId());
                data = tenantWithApiKey(created, token);
            } catch (RuntimeException e) {
                log.warn("[tenant] auto-create default API key failed for tenant {}", created.getId(), e);
            }
        }

        return ResponseEntity.status(201).body(data);
    }

    /**
     * tenant 序列化为 map 再加 api_key；map 序列化**各层键都按字母序**——递归深排序。
     */
    private Object tenantWithApiKey(TenantRowView tenant, String token) {
        JsonNode node = springMapper.valueToTree(tenant);
        Object sorted = deepSortKeys(node);
        @SuppressWarnings("unchecked")
        TreeMap<String, Object> m = (TreeMap<String, Object>) sorted;
        m.put("apiKey", token);
        return m;
    }

    /** 递归把 ObjectNode 转 TreeMap（字母序），数组保序，标量留 JsonNode */
    private static Object deepSortKeys(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            TreeMap<String, Object> out = new TreeMap<>();
            node.fields().forEachRemaining(e -> out.put(e.getKey(), deepSortKeys(e.getValue())));
            return out;
        }
        if (node.isArray()) {
            List<Object> out = new ArrayList<>();
            node.forEach(n -> out.add(deepSortKeys(n)));
            return out;
        }
        return node;
    }

    /** 每用户可拥有的租户数上限：cfg 底座 → 三层解析 */
    /** 该用户名下 OWNER 角色的空间数（TOCTOU 复检用）。 */
    private int countOwnedTenants(String userId) {
        int ownedNow = 0;
        for (TenantMember m : memberService.listByUser(userId)) {
            if (m != null && TenantRole.OWNER.value().equals(m.getRole())) {
                ownedNow++;
            }
        }
        return ownedNow;
    }

    private int resolveMaxOwnedTenantsPerUser() {
        long fallback = DEFAULT_MAX_OWNED_PER_USER;
        if (tenantProperties.maxOwnedPerUser() != null && tenantProperties.maxOwnedPerUser() != 0) {
            fallback = tenantProperties.maxOwnedPerUser();
        }
        return (int) systemSettingService.getInt(
                "tenant.max_owned_per_user", "RAGAGENT_TENANT_MAX_OWNED_PER_USER", fallback);
    }

    private static BizException quotaExceeded() {
        return new BizException(AppError.tooManyRequests(
                "reached self-service workspace quota; contact an administrator to raise the limit"));
    }

    /** 创建请求 binding：name required,min=1,max=128；description max=512（按码点计） */
    private static List<String> validateCreateBinding(CreateTenantRequest req) {
        List<String> errors = new ArrayList<>();
        String name = req == null ? null : req.name();
        if (name == null || name.isEmpty()) {
            errors.add(TenantRequestValidator.bindingError("Name", "required"));
        } else {
            int len = name.codePointCount(0, name.length());
            if (len < 1) {
                errors.add(TenantRequestValidator.bindingError("Name", "min"));
            } else if (len > 128) {
                errors.add(TenantRequestValidator.bindingError("Name", "max"));
            }
        }
        String description = req == null ? null : req.description();
        if (description != null && description.codePointCount(0, description.length()) > 512) {
            errors.add(TenantRequestValidator.bindingError("Description", "max"));
        }
        return errors;
    }

    /** 自助路径的请求载体（name/description）。 */
    static final class CreateTenantRequest {
        @JsonProperty("name")
        String name;
        @JsonProperty("description")
        String description;

        String name() { return name; }
        String description() { return description; }
    }
}
