package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.controller.vo.ClearContentsRespVo;
import com.ragagent.knowledge.controller.vo.TaskIdRespVo;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import com.ragagent.knowledge.service.management.KnowledgeBatchOpsService;
import com.ragagent.knowledge.support.access.KnowledgeRouteGuards;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识维护面：单文档删除（异步受理）与清空知识库内容。
 * 守卫链与 {@link KnowledgeController} 相同（见 {@link KnowledgeRouteGuards}）。
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1")
@Tag(name = "Knowledge")
public class KnowledgeMaintenanceController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeMaintenanceController.class);

    private final KnowledgeRecycleService recycleService;
    private final KnowledgeBatchOpsService batchOpsService;
    private final KnowledgeRouteGuards guards;

    public KnowledgeMaintenanceController(KnowledgeRecycleService recycleService,
                                          KnowledgeBatchOpsService batchOpsService,
                                          KnowledgeRouteGuards guards) {
        this.recycleService = recycleService;
        this.batchOpsService = batchOpsService;
        this.guards = guards;
    }

    /** 守卫链 + 搬移中拒绝（service 内）+ 异步删除语义。 */
    /**
     * 删除文档：异步受理（索引清理在后台进行）→ 202 + {@code {taskId}}。
     *
     * <p>为何不是 204：删除尚未完成，前端需要 taskId 轮询进度；
     * 同步完成的删除才用 204（见契约文档）。</p>
     */
    @DeleteMapping("/knowledge/{id}")
    public ResponseEntity<TaskIdRespVo> deleteKnowledge(@PathVariable("id") String id) {
        log.info("Start deleting knowledge, ID: {}", id);
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, true);
        String taskId = recycleService.recycleOne(safeId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new TaskIdRespVo(taskId));
    }

    /** Admin 路由门 + 仅 owner 租户可清。 */
    /** 清空知识库内容：异步受理 → 202 + {@code {deletedCount}}。 */
    @DeleteMapping("/knowledge-bases/{id}/knowledge")
    public ResponseEntity<ClearContentsRespVo> clearKnowledgeBaseContents(
            @PathVariable("id") String id) {
        log.info("Start clearing knowledge base contents");
        String kbId = LogSanitizer.sanitize(id);
        var kb = guards.requireKbAccess(kbId);
        Long callerTenant = TenantContext.currentTenantId();
        String role = TenantContext.currentRole();
        boolean admin = TenantRole.fromString(role)
                .hasPermission(TenantRole.ADMIN);
        if (kb.getTenantId() == null || !kb.getTenantId().equals(callerTenant) || !admin) {
            throw BizException.of(KnowledgeCode.KB_CLEAR_FORBIDDEN, 403);
        }
        int count = batchOpsService.clearKnowledgeBaseContents(kbId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ClearContentsRespVo(count));
    }

    private String requireKnowledgeId(String id) {
        String safeId = LogSanitizer.sanitize(id);
        if (safeId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        return safeId;
    }
}
