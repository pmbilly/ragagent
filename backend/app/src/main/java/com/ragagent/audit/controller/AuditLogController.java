package com.ragagent.audit.controller;

import com.ragagent.audit.api.AuditCode;
import com.ragagent.audit.api.KnowledgeBaseFacts;
import com.ragagent.audit.api.KnowledgeBaseGateway;
import com.ragagent.audit.assembler.AuditLogAssembler;
import com.ragagent.audit.controller.vo.AuditLogListRespVo;
import com.ragagent.audit.dto.AuditLogListResponse;
import com.ragagent.audit.dto.AuditLogQuery;
import com.ragagent.audit.service.AuditActorNameResolver;
import com.ragagent.audit.service.AuditLogService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审计日志端点。
 *
 * <h2>三个端点与守卫矩阵</h2>
 * <ul>
 *   <li>{@code GET /api/admin/v1/tenants/{id}/audit-log} — 空间审计流。
 *       守卫为租户匹配 + Admin+。<b>Admin+ 是刻意的</b>：拒绝历史不该让普通成员看到。</li>
 *   <li>{@code GET /api/admin/v1/knowledge-bases/{id}/activity} — 单个知识库的活动投影。
 *       守卫为 KB 归属/创建者或 Admin + KB 读权限，<b>刻意只对 JWT 开放</b>
 *       （没有任何工作区 API-Key 能力授予审计读取）。</li>
 *   <li>{@code GET /api/admin/v1/system/admin/audit-log} — 平台流（{@code tenant_id=0} 的行）。
 *       组级守卫 SystemAdmin，外加 API-Key 能力 {@code system_audit_read}。
 *       这条路由<b>不是</b>租户作用域的——system_settings 变更、管理员升/降级、
 *       配额批量写都写 tenant_id=0 的审计行，租户流永远看不到它们。</li>
 * </ul>
 *
 * <h2>响应形态</h2>
 * <p>三个端点都是 {@link AuditLogListResponse}：{@code {"items":[...],"nextCursor":N}}
 * （游标分页形态）。错误则走统一错误体
 * {@code {"error":{code,message,details}}}（租户 ID 非法 400、KB 权限 403、查询失败 500）。</p>
 *
 * <h2>分页语义</h2>
 * <p>游标是单调递增的 id（不是 created_at——重复时间戳不会打断翻页）：
 * 返回 id &lt; after_id 的行、最新在前。{@code next_cursor} 是本页最小 id，
 * 空页为 0，前端见到 0 就停止翻页。</p>
 */
@RestController
@ApiResult
@Tag(name = "Audit")
public class AuditLogController {

    private final AuditLogService auditLogService;
    private final KnowledgeBaseGateway knowledgeBaseGateway;
    private final AuditActorNameResolver actorNameResolver;

    public AuditLogController(AuditLogService auditLogService, KnowledgeBaseGateway knowledgeBaseGateway,
                              AuditActorNameResolver actorNameResolver) {
        this.auditLogService = auditLogService;
        this.knowledgeBaseGateway = knowledgeBaseGateway;
        this.actorNameResolver = actorNameResolver;
    }

    // ── 空间审计流 ───────────────────────────────────────────────────────

    /**
     * 空间审计流。
     *
     * <p>游标与页大小的解析是<b>容错</b>的：非法值一律当成"从最新开始"，
     * 免得配错的客户端在空请求/首页请求上直接吃 400。更严的校验属于前端。</p>
     *
     * <p>{@code UnscopedOnly=true}：租户流<b>只</b>看无作用域的行
     * （{@code scope_type = ''}）——知识库活动那些 {@code scope_type='knowledge_base'}
     * 的行属于各自的 KB 流，不该混进空间级 feed。</p>
     */
    @GetMapping("/api/admin/v1/tenants/{id}/audit-log")
    public ResponseEntity<AuditLogListRespVo> listTenantAuditLog(
            @PathVariable("id") String rawTenantId,
            @RequestParam(value = "afterId", required = false) String afterId,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "actor", required = false) String actor) {
        long tenantId = parseTenantIdFromPath(rawTenantId);

        long[] cursor = parseAuditCursor(afterId, limit);
        AuditLogQuery q = new AuditLogQuery(
                cursor[0], (int) cursor[1],
                action, outcome, actor,
                "", "", true);

        Long callerTenant = TenantContext.currentTenantId();
        long caller = callerTenant == null ? 0L : callerTenant;
        if (caller != tenantId) {
            // 平台 Key 允许 path tenant ≠ header tenant；TenantLine 会按 header 注入，
            // 与显式 path tenant 相与后恒空。路由已做 path-tenant 授权，可在 system 通道读。
            return ResponseEntity.ok(TenantSystemScope.call("平台 Key 跨租户审计流",
                    () -> listOrInternalError(tenantId, q)));
        }
        return ResponseEntity.ok(listOrInternalError(tenantId, q));
    }

    // ── 知识库活动流 ─────────────────────────────────────────────────────

    /**
     * 单个知识库的 durable 活动投影。
     *
     * <p>路由侧已经解析过 KB 访问权；本方法补一道<b>归属空间</b>检查，
     * 让组织级共享的消费方无法窥探源工作空间的 actor 与配置历史。</p>
     *
     * <h2>三层判定（顺序即生效顺序）</h2>
     * <ol>
     *   <li><b>KB 不存在</b> → 404 AppError 信封 {@code knowledge base not found}。</li>
     *   <li><b>调用方租户 ≠ KB 归属租户</b> → 403 AppError 信封
     *       {@code knowledge base activity is only available in the owner workspace}。</li>
     *   <li><b>既不是创建者、角色又低于 Admin</b> → 403 <b>路由守卫形态</b>
     *       {@code {"error":"Forbidden: must own the resource or have the required role"}}
     *       ——该判定先于业务处理执行，客户端看到的是守卫形态字符串
     *       （处理器内部不再重复同义检查）。</li>
     * </ol>
     */
    @GetMapping("/api/admin/v1/knowledge-bases/{id}/activity")
    public ResponseEntity<AuditLogListRespVo> listKnowledgeBaseActivity(
            @PathVariable("id") String kbId,
            @RequestParam(value = "afterId", required = false) String afterId,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "actor", required = false) String actor) {

        // KB 事实解析覆盖本租户 + 未删除。
        // ⚠️ 共享空间（kb_shares）能力未接入 → 跨租户的 KB 在这里直接落 404
        // （共享场景语义上是 403，暂缺）。
        KnowledgeBaseFacts kb = knowledgeBaseGateway.findFacts(kbId);
        if (kb == null) {
            throw BizException.of(AuditCode.KB_NOT_FOUND, 404);
        }

        Long callerTenantId = TenantContext.currentTenantId();
        long caller = callerTenantId == null ? 0L : callerTenantId;
        long kbTenant = kb.tenantId() == null ? 0L : kb.tenantId();
        if (caller == 0 || kbTenant != caller) {
            throw BizException.of(AuditCode.KB_ACTIVITY_FORBIDDEN, 403);
        }

        String actorId = TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId();
        TenantRole role = currentRoleOrViewer();
        String creatorId = kb.creatorId() == null ? "" : kb.creatorId();
        if (!creatorId.equals(actorId) && !role.hasPermission(TenantRole.ADMIN)) {
            // 守卫形态拒绝：不是 AppError 信封（见方法注释第 3 条）。
            throw BizException.of(AuditCode.OWNERSHIP_REQUIRED, 403);
        }

        long[] cursor = parseAuditCursor(afterId, limit);
        AuditLogQuery q = new AuditLogQuery(
                cursor[0], (int) cursor[1],
                action, outcome, actor,
                "knowledge_base", kbId, false);

        return ResponseEntity.ok(listOrInternalError(kbTenant, q));
    }

    // ── 平台审计流 ───────────────────────────────────────────────────────

    /**
     * 平台审计流。
     *
     * <p>游标/页大小解析与租户版一致，让前端共用同一套调用形状；对垃圾输入同样容错，
     * 因为空请求/首次请求不该被弹回。</p>
     *
     * <p><b>tenant_id=0 是系统作用域约定</b>——无论 URL、上下文还是请求头里有什么，
     * 都必须硬钉到 0。从 URL/上下文读 tenant_id 的回归会把各租户的 rbac.* 行泄进平台流
     * （反过来也会让 SystemAdmin 看不到平台自己的 system.* 行）。</p>
     */
    @GetMapping("/api/admin/v1/system/admin/audit-log")
    public ResponseEntity<AuditLogListRespVo> listSystemAuditLog(
            @RequestParam(value = "afterId", required = false) String afterId,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "actor", required = false) String actor) {
        long[] cursor = parseAuditCursor(afterId, limit);
        AuditLogQuery q = new AuditLogQuery(
                cursor[0], (int) cursor[1],
                action, outcome, actor,
                "", "", false);

        // tenant_id=0 是系统作用域行；TenantLine 默认会把当前租户谓词注入进来，
        // 与显式 tenant_id=0 相与后恒空，故走受控系统通道（显式 0 过滤仍在仓储层）。
        return ResponseEntity.ok(TenantSystemScope.call("平台审计流（tenant_id=0）",
                () -> listOrInternalError(0L, q)));
    }

    // ── 工具方法 ─────────────────────────────────────────────────────────

    /**
     * 统一错误转换：
     *
     * <p>要点是<b>把原始错误消息带进响应体</b>（前端在抽屉的 error alert 里逐字显示它）；
     * 若不在这里转换，异常会落到 {@code GlobalExceptionHandler.handleOther}，
     * 消息被换成固定的 {@code "Internal server error"}。</p>
     */
    private AuditLogListRespVo listOrInternalError(long tenantId, AuditLogQuery q) {
        try {
            AuditLogListResponse response = auditLogService.listResponse(tenantId, q);
            return AuditLogAssembler.toVo(response, actorNameResolver.resolve(response));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BizException(AppError.of(AuditCode.LIST_FAILED, 500).withDetails(e.getMessage()));
        }
    }

    /**
     * 空 → {@code workspace id is required}；非数字或 0 → {@code workspace id must be a
     * positive integer}。两者都是 400 的 AppError 校验错误。
     */
    private static long parseTenantIdFromPath(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw BizException.of(AuditCode.WORKSPACE_ID_REQUIRED, 400);
        }
        long v;
        try {
            v = Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw BizException.of(AuditCode.WORKSPACE_ID_INVALID, 400);
        }
        if (v <= 0) {
            throw BizException.of(AuditCode.WORKSPACE_ID_INVALID, 400);
        }
        return v;
    }

    /**
     * {@code afterId} 解析失败一律归 0；
     * {@code limit} 解析失败或非正一律归 0（"0 让仓储用它自己的默认值 50"）。
     *
     * <p>负数与溢出都算解析失败，所以 {@code afterId=-1} 也归 0。</p>
     *
     * @return 长度为 2 的数组 {afterId, limit}
     */
    private static long[] parseAuditCursor(String rawAfterId, String rawLimit) {
        long afterId = 0L;
        if (rawAfterId != null && !rawAfterId.isEmpty()) {
            try {
                long v = Long.parseLong(rawAfterId);
                if (v >= 0) {
                    afterId = v;
                }
            } catch (NumberFormatException ignored) {
                // 容错：垃圾游标 = 从最新开始
            }
        }
        int limit = 0;
        if (rawLimit != null && !rawLimit.isEmpty()) {
            try {
                int v = Integer.parseInt(rawLimit);
                if (v > 0) {
                    limit = v;
                }
            } catch (NumberFormatException ignored) {
                // 容错：垃圾 limit = 用仓储默认值
            }
        }
        return new long[] {afterId, limit};
    }

    /**
     * 角色未附加或非法时<b>回落 Viewer</b>（fail-closed）。
     *
     * <p>⚠️ 与 {@code RoutePolicyInterceptor} 里的 {@code TenantRole.fromString} 写法有意不同：
     * 那边不回落到 Viewer（UNKNOWN 的 level 0 对任何角色下限都更严）。本控制器需要
     * Viewer 回落，才能放行"创建者本人但未附加角色"这类路径。</p>
     */
    private static TenantRole currentRoleOrViewer() {
        TenantRole r = TenantRole.fromString(TenantContext.currentRole());
        return r.isValid() ? r : TenantRole.VIEWER;
    }
}
