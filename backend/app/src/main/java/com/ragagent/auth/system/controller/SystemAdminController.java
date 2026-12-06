package com.ragagent.auth.system.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditOutcome;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.auth.api.AdminUserView;
import com.ragagent.auth.api.CreateUserResult;
import com.ragagent.auth.api.SystemCode;
import com.ragagent.auth.api.TenantAPIKeyCreateResponse;
import com.ragagent.auth.api.TenantAPIKeyResponse;
import com.ragagent.auth.api.TenantStorageQuotaPort;
import com.ragagent.auth.apikey.service.ApiKeyAdminAdapter;
import com.ragagent.auth.system.dto.SystemDtos;
import com.ragagent.auth.system.dto.SystemSettingResponse;
import com.ragagent.auth.system.service.RuntimeJobViewService;
import com.ragagent.auth.system.service.SystemAdminUserService;
import com.ragagent.auth.system.service.SystemSettingService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.tenant.APIKeyCapability;
import com.ragagent.framework.tenant.APIKeyScopeType;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.framework.web.RejectEmptyBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * /api/v1/system/admin 组：用户管理 / 平台 API Key / 系统设置 / 运行时队列 / 配额批量应用。
 *
 * <p>整组 SystemAdmin 守卫；审计埋点（promote/revoke/reset/create/api-key/quota）全部落
 * tenant_id=0 的平台行（best-effort）。</p>
 *
 * <p><b>响应形态</b>：裸资源对象（无 {@code data}/{@code success} 包装）；
 * 动作成功（重置密码 / 删除密钥 / 重置设置）→ 204；错误一律 AppError 信封
 * （请求校验用显式 message，如 {@code userId: 不能为空}）。</p>
 *
 * <p><b>runtime/queues 读 JobRunr 存储</b>：概览计数取 {@code JobStats} 聚合成
 * 单行 {@code jobrunr}，任务页按 JobRunr 状态分页；未启用 JobRunr 的部署/测试档
 * 退化为 available=false + 空列表。删除/取消/立即执行与清空死信未接入 →
 * 503 "Task queue is unavailable"。</p>
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1/system/admin")
@Tag(name = "System")
public class SystemAdminController {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final SystemAdminUserService users;
    private final SystemSettingService settings;
    private final ApiKeyAdminAdapter apiKeyAdmin;
    private final AuditWritePort auditWriter;
    private final TenantStorageQuotaPort tenantStorageQuotaPort;
    private final RuntimeJobViewService runtimeJobs;

    public SystemAdminController(SystemAdminUserService users,
                                 SystemSettingService settings,
                                 ApiKeyAdminAdapter apiKeyAdmin,
                                 AuditWritePort auditWriter,
                                 TenantStorageQuotaPort tenantStorageQuotaPort,
                                 RuntimeJobViewService runtimeJobs) {
        this.tenantStorageQuotaPort = tenantStorageQuotaPort;
        this.users = users;
        this.settings = settings;
        this.apiKeyAdmin = apiKeyAdmin;
        this.auditWriter = auditWriter;
        this.runtimeJobs = runtimeJobs;
    }

    // ──：系统管理员升降级 ──────────────────────────────────────────────

    /** promote 请求（userId 与 email 二选一，userId 优先）。 */
    public record PromoteRequest(String userId, String email) {
    }

    @PostMapping("/promote")
    public ResponseEntity<SystemDtos.UserInfoResponse> promote(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false) PromoteRequest req) {
        String uid = req.userId() == null ? "" : req.userId().trim();
        String mail = req.email() == null ? "" : req.email().trim();
        if (uid.isEmpty() && mail.isEmpty()) {
            throw BizException.of(SystemCode.USER_LOOKUP_PARAMS, 400);
        }
        AdminUserView user = uid.isEmpty() ? users.getUserByEmail(mail) : users.getUserById(uid);
        if (user == null) {
            throw BizException.of(SystemCode.USER_NOT_FOUND, 404);
        }
        if (user.isIsSystemAdmin()) {
            users.emitAdminAudit(AuditAction.SYSTEM_ADMIN_PROMOTED, user, Map.of(
                    "target_email", user.getEmail(),
                    "target_username", user.getUsername(),
                    "idempotent", true));
            return ResponseEntity.ok(SystemDtos.UserInfoResponse.from(user));
        }
        AdminUserView promoted = users.promote(user);
        users.emitAdminAudit(AuditAction.SYSTEM_ADMIN_PROMOTED, promoted, Map.of(
                "target_email", promoted.getEmail(),
                "target_username", promoted.getUsername(),
                "idempotent", false));
        return ResponseEntity.ok(SystemDtos.UserInfoResponse.from(promoted));
    }

    /** revoke 请求。 */
    public record RevokeRequest(@NotBlank(message = "userId: must not be blank") String userId) {
    }

    @PostMapping("/revoke")
    public ResponseEntity<SystemDtos.UserInfoResponse> revoke(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false) RevokeRequest req) {
        String callerId = TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId();
        AdminUserView user = users.revoke(req.userId(), callerId);
        if (!user.isIsSystemAdmin()) {
            // ErrUserNotSystemAdmin → 幂等 200（changed=false 审计）
            users.emitAdminAudit(AuditAction.SYSTEM_ADMIN_REVOKED, user, Map.of(
                    "target_email", user.getEmail(),
                    "target_username", user.getUsername(),
                    "changed", false));
            return ResponseEntity.ok(SystemDtos.UserInfoResponse.from(user));
        }
        users.emitAdminAudit(AuditAction.SYSTEM_ADMIN_REVOKED, user, Map.of(
                "target_email", user.getEmail(),
                "target_username", user.getUsername(),
                "changed", true));
        return ResponseEntity.ok(SystemDtos.UserInfoResponse.from(user));
    }

    @GetMapping("/list")
    public ResponseEntity<SystemDtos.SystemAdminListResponse> listAdmins(
            @RequestParam(name = "offset", required = false) String offset,
            @RequestParam(name = "limit", required = false) String limit) {
        // best-effort 分页解析：非法值回落默认（不 400）
        int off = 0;
        int lim = 50;
        if (offset != null && !offset.isEmpty()) {
            try {
                int n = Integer.parseInt(offset);
                if (n >= 0) {
                    off = n;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (limit != null && !limit.isEmpty()) {
            try {
                int n = Integer.parseInt(limit);
                if (n > 0) {
                    lim = n;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (lim > 200) {
            lim = 200;
        }
        PageResult<AdminUserView> page = users.listSystemAdmins(off, lim);
        List<SystemDtos.UserInfoResponse> infos = new ArrayList<>();
        for (AdminUserView u : page.items()) {
            infos.add(SystemDtos.UserInfoResponse.from(u));
        }
        return ResponseEntity.ok(new SystemDtos.SystemAdminListResponse(page.total(), infos));
    }

    // ── 用户管理 ──────────────────────────────────────────────────────────

    /** 密码重置请求。 */
    public record ResetPasswordRequest(
            @NotBlank(message = "email: must not be blank") String email,
            @NotBlank(message = "newPassword: must not be blank") String newPassword) {
    }

    @PostMapping("/users/reset-password")
    public ApiResponse<Void> resetPassword(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    ResetPasswordRequest req) {
        String email = req.email().trim();
        if (!SystemAdminUserService.isValidEmail(email)) {
            throw BizException.of(SystemCode.PW_RESET_PARAMS, 400);
        }
        String policyError = users.validatePasswordPolicy(req.newPassword(), users.complexPasswordEnabled());
        if (policyError != null) {
            throw passwordPolicyError(policyError);
        }
        AdminUserView user = users.getUserByEmail(email);
        if (user == null) {
            throw BizException.of(SystemCode.USER_NOT_FOUND, 404);
        }
        String callerId = TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId();
        if (callerId.equals(user.getId())) {
            throw BizException.of(SystemCode.PW_RESET_SELF, 400);
        }
        users.adminResetPassword(user, req.newPassword());
        users.emitAdminAudit(AuditAction.SYSTEM_USER_PASSWORD_RESET, user, Map.of(
                "target_email", user.getEmail(),
                "target_username", user.getUsername(),
                "sessions_revoked", true));
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /** 创建用户请求（username 2-50 字符；password 缺省/为 null 时服务端生成）。 */
    public record CreateUserRequest(
            @NotBlank(message = "username: must not be blank") String username,
            @NotBlank(message = "email: must not be blank") String email,
            String password) {
    }

    @PostMapping("/users/create")
    public ResponseEntity<SystemDtos.CreateUserResponse> createUser(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false) CreateUserRequest req) {
        if (!SystemAdminUserService.isValidEmail(req.email())
                || req.username().length() < 2 || req.username().length() > 50) {
            throw BizException.of(SystemCode.USER_CREATE_PARAMS, 400);
        }
        boolean passwordPresent = req.password() != null;
        CreateUserResult result = users.adminCreateUser(
                req.username(), req.email(), req.password(), passwordPresent,
                users.resolveDefaultTenantMode());
        return switch (result) {
            case CreateUserResult.Idempotent idem -> {
                users.emitAdminAudit(AuditAction.SYSTEM_USER_CREATED, idem.user(), Map.of(
                        "target_email", idem.user().getEmail(),
                        "target_username", idem.user().getUsername(),
                        "password_generated", false,
                        "idempotent", true));
                yield ResponseEntity.ok(new SystemDtos.CreateUserResponse(
                        SystemDtos.UserInfoResponse.from(idem.user()), null));
            }
            case CreateUserResult.Created created -> {
                users.emitAdminAudit(AuditAction.SYSTEM_USER_CREATED, created.user(), Map.of(
                        "target_email", created.user().getEmail(),
                        "target_username", created.user().getUsername(),
                        "password_generated", !created.generatedPassword().isEmpty(),
                        "idempotent", false));
                yield ResponseEntity.status(HttpStatus.CREATED).body(new SystemDtos.CreateUserResponse(
                        SystemDtos.UserInfoResponse.from(created.user()),
                        created.generatedPassword().isEmpty() ? null : created.generatedPassword()));
            }
        };
    }

    // ── 平台 API Key ──────────────────────────────────────────────────────

    /** 平台 API Key 创建请求（expiresAtUnix 是 epoch 秒）。 */
    public record PlatformAPIKeyCreateRequest(
            @NotBlank(message = "name: must not be blank") String name,
            List<String> capabilities,
            Long expiresAtUnix) {
    }

    @GetMapping("/api-keys")
    public ResponseEntity<List<TenantAPIKeyResponse>> listPlatformKeys() {
        return ResponseEntity.ok(apiKeyAdmin.listPlatformMasked());   // 脱敏在 port 实现侧 ✓
    }

    @PostMapping("/api-keys")
    public ResponseEntity<TenantAPIKeyCreateResponse> createPlatformKey(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    PlatformAPIKeyCreateRequest req) {
        List<String> capabilities = req.capabilities() == null ? List.of() : req.capabilities();
        List<String> normalized = APIKeyCapability.normalizeAll(capabilities);
        if (normalized.isEmpty() || normalized.size() != capabilities.size()) {
            throw BizException.of(SystemCode.KEY_CAPABILITIES_REQUIRED, 400);
        }
        java.time.OffsetDateTime expiresAt = null;
        if (req.expiresAtUnix() != null) {
            expiresAt = java.time.Instant.ofEpochSecond(req.expiresAtUnix())
                    .atOffset(java.time.ZoneOffset.UTC);
            if (!expiresAt.toInstant().isAfter(java.time.Instant.now())) {
                throw BizException.of(SystemCode.KEY_EXPIRY_FUTURE, 400);
            }
        }
        TenantAPIKeyCreateResponse created = apiKeyAdmin.createPlatformMasked(req.name().trim(), normalized, expiresAt);
        emitAPIKeyAudit(AuditAction.SYSTEM_API_KEY_CREATED, Long.parseLong(created.id()), created.capabilities());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);   // 脱敏/投影在 port 实现侧
    }

    @DeleteMapping("/api-keys/{keyId}")
    public ApiResponse<Void> deletePlatformKey(@PathVariable("keyId") String keyId) {
        long id;
        try {
            id = Long.parseLong(keyId);
        } catch (NumberFormatException e) {
            id = 0;
        }
        if (id == 0) {
            throw BizException.of(SystemCode.KEY_INVALID_ID, 400);
        }
        try {
            apiKeyAdmin.revokePlatform(id);
        } catch (RuntimeException e) {
            throw BizException.of(SystemCode.KEY_NOT_FOUND, 404);
        }
        emitAPIKeyAudit(AuditAction.SYSTEM_API_KEY_REVOKED, id, List.of());
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }


    /** API-Key 审计（details: scopeType/capabilities；target_type=api_key）。 */
    private void emitAPIKeyAudit(String action, long keyId, List<String> capabilities) {
        var details = new LinkedHashMap<String, Object>();
        details.put("scopeType", APIKeyScopeType.PLATFORM);
        details.put("capabilities", capabilities);
        auditWriter.logBestEffort(new AuditWritePort.AuditRecord(
                0L,
                TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId(),
                SystemAdminUserService.systemAuditActorRole(),
                action,
                "api_key",
                String.valueOf(keyId),
                "",
                "",
                "",
                AuditOutcome.SUCCESS,
                MAPPER.valueToTree(details).toString()));
    }

    // ──：系统设置 ──────────────────────────────────────────────────────

    /** 管理员重置密码面的密码策略错误（旧对外码 1000）。 */
    private static BizException passwordPolicyError(String policyError) {
        return BizException.of("password must be 8-32 characters and must contain uppercase and lowercase letters, numbers, and special characters".equals(policyError)
                ? SystemCode.PASSWORD_POLICY_COMPLEX : SystemCode.PASSWORD_POLICY_BASE, 400);
    }

    @GetMapping("/settings")
    public ResponseEntity<List<SystemSettingResponse>> listSettings() {
        return ResponseEntity.ok(settings.list().stream()
                .map(SystemSettingResponse::from).toList());
    }

    @GetMapping("/settings/{key}")
    public ResponseEntity<SystemSettingResponse> getSetting(
            @PathVariable("key") String key) {
        return ResponseEntity.ok(SystemSettingResponse.from(settings.get(key)));
    }

    /** 设置更新请求（value 必填）。 */
    public record UpdateSettingRequest(@NotNull(message = "value: must not be blank") Object value) {
    }

    @PutMapping("/settings/{key}")
    public ResponseEntity<SystemSettingResponse> updateSetting(
            @PathVariable("key") String key,
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    UpdateSettingRequest req) {
        return ResponseEntity.ok(SystemSettingResponse.from(
                settings.update(key, MAPPER.valueToTree(req.value()))));
    }

    @DeleteMapping("/settings/{key}")
    public ApiResponse<Void> resetSetting(@PathVariable("key") String key) {
        settings.reset(key);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 运行时队列（JobRunr） ─────────────────────────────────────────────

    /** 运行时队列名（isKnownRuntimeQueue 的判定集）。 */
    private static final List<String> KNOWN_QUEUES = List.of(
            RuntimeJobViewService.JOBRUNR_QUEUE,
            "default", "chat_attachment", "postprocess", "summary", "multimodal",
            "graph", "question", "memory", "sync", "low", "wiki");

    @GetMapping("/runtime/queues")
    public ResponseEntity<SystemDtos.RuntimeQueuesResponse> runtimeQueues() {
        // 每池 concurrency = setting/env/默认 的正数折叠
        int core = positive("asynq.core_concurrency", "RAGAGENT_ASYNQ_CORE_CONCURRENCY", 8);
        int postProcess = positive("asynq.postprocess_concurrency",
                "RAGAGENT_ASYNQ_POSTPROCESS_CONCURRENCY", 2);
        int enrichment = positive("asynq.enrichment_concurrency",
                "RAGAGENT_ASYNQ_ENRICHMENT_CONCURRENCY", 12);
        int maintenance = positive("asynq.maintenance_concurrency",
                "RAGAGENT_ASYNQ_MAINTENANCE_CONCURRENCY", 4);
        int shared = positive("asynq.shared_concurrency", "RAGAGENT_ASYNQ_SHARED_CONCURRENCY", 6);
        int wiki = positive("asynq.wiki_concurrency", "RAGAGENT_WIKI_ASYNQ_CONCURRENCY", 8);
        int upstreamTotal = core + postProcess + enrichment + maintenance + shared;
        // queue_count = 各池的 QueueDefinitions 条目数 / 共享池 = SharedWeight>0 的条目数
        List<SystemDtos.RuntimeWorkerPool> pools = List.of(
                new SystemDtos.RuntimeWorkerPool("core", core, 2, 0, 0, 0, 0),
                new SystemDtos.RuntimeWorkerPool("postprocess", postProcess, 1, 0, 0, 0, 0),
                new SystemDtos.RuntimeWorkerPool("enrichment", enrichment, 5, 0, 0, 0, 0),
                new SystemDtos.RuntimeWorkerPool("maintenance", maintenance, 2, 0, 0, 0, 0),
                new SystemDtos.RuntimeWorkerPool("shared", shared, 7, 0, 0, 0, 0),
                new SystemDtos.RuntimeWorkerPool("wiki", wiki, 1, 0, 0, 0, 0));
        // 队列计数取 JobRunr JobStats 聚合行；未启用 JobRunr → available=false + []。
        // 本地限流器 RuntimeStats 恒可用（available=true）且进程内无已获取信号量 → []
        RuntimeJobViewService.QueueSnapshot snapshot = runtimeJobs.snapshot();
        return ResponseEntity.ok(new SystemDtos.RuntimeQueuesResponse(
                snapshot.available(), upstreamTotal, upstreamTotal, wiki, pools,
                snapshot.queues(), true, List.of(), snapshot.timestamp()));
    }

    /** 正数折叠（<1 → fallback）。 */
    private int positive(String key, String env, int fallback) {
        long v = settings.getInt(key, env, fallback);
        return v < 1 ? fallback : (int) v;
    }

    @GetMapping("/runtime/queues/{queue}/tasks")
    public ResponseEntity<SystemDtos.RuntimeTasksResponse> listRuntimeTasks(
            @PathVariable("queue") String queue,
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "pageSize", required = false) String pageSize,
            HttpServletRequest servletRequest) {
        if (!KNOWN_QUEUES.contains(queue)) {
            throw BizException.of(SystemCode.TASK_QUEUE_UNKNOWN, 400);
        }
        if (state == null || !List.of("pending", "active", "scheduled", "retry", "archived", "completed")
                .contains(state)) {
            throw BizException.of(SystemCode.TASK_STATE_UNKNOWN, 400);
        }
        // 分页大小：默认 20；<1 → 20；>100 → 100；非法 → 20
        int size;
        try {
            size = pageSize == null ? 20 : Integer.parseInt(pageSize);
        } catch (NumberFormatException e) {
            size = 20;
        }
        if (size < 1) {
            size = 20;
        }
        if (size > 100) {
            size = 100;
        }
        // cursor 由前端回传；不声明为 @RequestParam 以保持 OpenAPI 形状不变
        RuntimeJobViewService.TaskPage page =
                runtimeJobs.tasks(queue, state, size, servletRequest.getParameter("cursor"));
        return ResponseEntity.ok(new SystemDtos.RuntimeTasksResponse(
                page.available(), page.tasks(), page.pageSize(), page.hasMore(), page.nextCursor()));
    }

    @PostMapping("/runtime/queues/{queue}/tasks/{taskId}/actions/{action}")
    public ResponseEntity<Void> mutateRuntimeTask(@PathVariable("queue") String queue,
                                               @PathVariable("taskId") String taskId,
                                               @PathVariable("action") String action) {
        if (!KNOWN_QUEUES.contains(queue) || taskId.isEmpty()) {
            throw BizException.of(SystemCode.TASK_ID_INVALID, 400);
        }
        runtimeJobs.mutateTask(queue, taskId, action);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/runtime/queues/{queue}/archived")
    public ResponseEntity<SystemDtos.RuntimePurgeResponse> purgeArchived(
            @PathVariable("queue") String queue) {
        if (!KNOWN_QUEUES.contains(queue)) {
            throw BizException.of(SystemCode.TASK_QUEUE_INVALID, 400);
        }
        int deleted = runtimeJobs.purgeArchived(queue);
        return ResponseEntity.ok(new SystemDtos.RuntimePurgeResponse(true, deleted));
    }

    // ── 配额批量应用 ──────────────────────────────────────────────────────

    /** 配额批量应用结果（affected = 被重置的租户数）。 */
    public record StorageQuotaApplyResponse(int affected, long quotaBytes, long quotaGb) {
    }

    @PostMapping("/tenants/apply-default-storage-quota")
    public ResponseEntity<StorageQuotaApplyResponse> applyDefaultStorageQuota() {
        long gb = settings.getInt("tenant.default_storage_quota_gb",
                "RAGAGENT_TENANT_DEFAULT_STORAGE_QUOTA_GB", 10);
        if (gb <= 0) {
            gb = 10;
        }
        long quotaBytes = gb * 1024 * 1024 * 1024;
        // 全表写走具名 Mapper 方法（FullTableWriteGuard 登记例外），不再匿名 update(null, wrapper)
        int affected = tenantStorageQuotaPort.applyDefaultStorageQuota(quotaBytes);
        var details = new LinkedHashMap<String, Object>();
        details.put("quotaBytes", quotaBytes);
        details.put("quotaGb", gb);
        details.put("affected", affected);
        auditWriter.logBestEffort(new AuditWritePort.AuditRecord(
                0L,
                TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId(),
                SystemAdminUserService.systemAuditActorRole(),
                AuditAction.SYSTEM_SETTING_CHANGED,
                "tenant_storage_quota",
                "all",
                "",
                "",
                "",
                AuditOutcome.SUCCESS,
                MAPPER.valueToTree(details).toString()));
        return ResponseEntity.ok(new StorageQuotaApplyResponse(affected, quotaBytes, gb));
    }
}
