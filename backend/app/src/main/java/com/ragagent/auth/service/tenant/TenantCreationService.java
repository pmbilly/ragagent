package com.ragagent.auth.service.tenant;

import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.apikey.service.ApiKeyAdminAdapter;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.CreateTenantRequest;
import com.ragagent.auth.dto.tenant.TenantCreateRespVo;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.service.account.UserService;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * POST /tenants 创建租户协作者（自 {@code TenantCatalogController} 拆出）：自助/超管双路径、配额预检与
 * TOCTOU 复检、owner 引导与 tenantless 回填、auto_create_api_key 兼容。
 * <p>Spring 容器管理（构造器注入）——由 {@code TenantCatalogController} 与
 * {@code TenantKVController} 按需注入，不在控制器内手工 {@code new}。</p>
 */
@Service
public class TenantCreationService {

    private static final Logger log = LoggerFactory.getLogger(TenantCreationService.class);

    private final TenantService tenantService;
    private final TenantMemberService memberService;
    private final UserService userService;
    private final SystemSettingGateway systemSettingService;
    private final ApiKeyAdminAdapter apiKeyAdmin;
    private final TenantProperties tenantProperties;

    TenantCreationService(TenantService tenantService,
                    TenantMemberService memberService,
                    UserService userService,
                    SystemSettingGateway systemSettingService,
                    ApiKeyAdminAdapter apiKeyAdmin,
                    TenantProperties tenantProperties) {
        this.tenantService = tenantService;
        this.memberService = memberService;
        this.userService = userService;
        this.systemSettingService = systemSettingService;
        this.apiKeyAdmin = apiKeyAdmin;
        this.tenantProperties = tenantProperties;
    }

    /** 每用户可拥有的租户数默认上限。 */
    private static final int DEFAULT_MAX_OWNED_PER_USER = 10;

    // ── POST /tenants ───────────────────────────────────────────────────────

    public TenantCreateRespVo createTenant(CreateTenantRequest request) {
        User caller = userService.getCurrentUser();
        if (caller == null) {
            throw BizException.of(TenantCode.CREATE_AUTH_REQUIRED, 401);
        }
        TenantAPIKeyScope scope = APIKeyScopeContext.current();
        boolean platformCaller = scope != null && scope.isPlatform();
        boolean catalogManager = caller.isCanAccessAllTenants() || platformCaller;

        // 部署级自助开关（三层解析：以 config 为底，SystemSettingGateway 再叠 DB/env）
        if (!catalogManager && !systemSettingService.getBool(
                "tenant.self_service_creation_enabled",
                "RAGAGENT_TENANT_SELF_SERVICE_CREATION_ENABLED",
                tenantProperties.isSelfServiceCreationEnabled())) {
            throw BizException.of(TenantCode.CREATION_DISABLED, 403);
        }

        TenantRowView tenantData = toRowView(request);
        if (catalogManager) {
            tenantData.setId(null); // 主键恒由 DB 生成
        } else {
            // 配额预检：cap>0 且 owner 计数 ≥ cap → 429
            int cap = resolveMaxOwnedTenantsPerUser();
            if (cap > 0) {
                int owned = 0;
                for (TenantMember m : memberService.listByUser(IdCodec.format(caller.getId()))) {
                    if (m != null && TenantRole.OWNER.value().equals(m.getRole())) {
                        owned++;
                    }
                }
                if (owned >= cap) {
                    throw quotaExceeded();
                }
            }
            tenantData.setName(request.name().strip());
            tenantData.setDescription(request.description() == null ? "" : request.description().strip());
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
            throw new BizException(AppError.of(TenantCode.CREATE_FAILED, 500).withDetails(e.getMessage()));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BizException(AppError.of(TenantCode.CREATE_FAILED, 500).withDetails(e.getMessage()));
        }

        // Owner 引导：失败回滚租户。平台 Key 不建成员。
        if (!platformCaller) {
            try {
                memberService.ensureOwner(IdCodec.format(caller.getId()), created.getId());
            } catch (RuntimeException e) {
                tenantService.deleteTenant(created.getId());
                throw new BizException(AppError.of(TenantCode.CREATE_OWNERSHIP_FAILED, 500).withDetails(e.getMessage()));
            }
            // TOCTOU 复检：提交后再数一遍，超帽回滚（cap<=0 表示不限帽，不触发）
            if (!caller.isCanAccessAllTenants()) {
                int cap = resolveMaxOwnedTenantsPerUser();
                int ownedNow = cap > 0 ? countOwnedTenants(IdCodec.format(caller.getId())) : 0;
                if (ownedNow > cap) {
                    memberService.removeMember(IdCodec.format(caller.getId()), created.getId());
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
                        memberService.removeMember(IdCodec.format(caller.getId()), created.getId());
                    } catch (RuntimeException ignored) {
                        // 尽力回滚
                    }
                }
                tenantService.deleteTenant(created.getId());
                throw new BizException(AppError.of(TenantCode.DEFAULT_WS_FAILED, 500).withDetails(e.getMessage()));
            }
        }

        // auto_create_api_key 兼容路径：失败不拖垮创建
        String apiKey = null;
        if (!platformCaller && systemSettingService.getBool(
                "tenant.auto_create_api_key", "RAGAGENT_TENANT_AUTO_CREATE_API_KEY", false)) {
            try {
                // 走管理口 ✓
                apiKey = apiKeyAdmin.createDefaultTenantKey(created.getId());
            } catch (RuntimeException e) {
                log.warn("[tenant] auto-create default API key failed for tenant {}", created.getId(), e);
            }
        }

        return TenantCreateRespVo.from(created, apiKey);
    }

    /** 请求 → 视图：只拷调用方可配置字段，服务端字段一律留空由 service 生成。 */
    private static TenantRowView toRowView(CreateTenantRequest request) {
        TenantRowView view = new TenantRowView();
        view.setName(request.name());
        view.setDescription(request.description());
        view.setStorageQuota(request.storageQuota());
        view.setBusiness(request.business());
        view.setRetrieverEngines(request.retrieverEngines());
        view.setContextConfig(request.contextConfig());
        view.setWebSearchConfig(request.webSearchConfig());
        view.setParserEngineConfig(request.parserEngineConfig());
        view.setCredentials(request.credentials());
        view.setStorageEngineConfig(request.storageEngineConfig());
        view.setChatHistoryConfig(request.chatHistoryConfig());
        view.setRetrievalConfig(request.retrievalConfig());
        view.setMemoryConfig(request.memoryConfig());
        return view;
    }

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
        return BizException.of(TenantCode.QUOTA_EXCEEDED, 429);
    }
}
