package com.ragagent.retrieval.hybrid;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.RetrievalCode;
import java.util.List;

/**
 * 检索读面的唯一归属校验入口：请求的每个 KB 都必须解析出检索事实，且归属当前租户。
 *
 * <p>放在 HybridSearch 编排入口而不是各引擎内：ES / Milvus / pgvector 共用这一处，
 * 越权在进入引擎前即被拒；引擎只负责按 {@code knowledge_base_id} 过滤。</p>
 *
 * <p>口径：有请求收窄但存在解析不到（不存在或不在当前租户可见范围）→ 404；
 * 解析到了但属主租户不同 → 403；当前线程没有 Java 租户 → 400，不按"无租户即系统"放行。</p>
 */
final class RetrievalScopeGuard {

    private RetrievalScopeGuard() {
    }

    static void requireOwned(List<String> requestedIds, List<KnowledgeBaseSearchFacts> resolved) {
        if (resolved.size() != requestedIds.size()) {
            throw BizException.of(FrameworkCode.NOT_FOUND, 404);
        }
        Long caller = TenantContext.currentTenantId();
        if (caller == null) {
            throw BizException.of(RetrievalCode.TENANT_CONTEXT_MISSING, 400);
        }
        for (KnowledgeBaseSearchFacts kb : resolved) {
            if (kb.tenantId() == null || !caller.equals(kb.tenantId())) {
                throw BizException.of(FrameworkCode.FORBIDDEN, 403);
            }
        }
    }
}
