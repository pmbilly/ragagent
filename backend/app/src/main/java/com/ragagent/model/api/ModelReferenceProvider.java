package com.ragagent.model.api;

import java.util.List;

/**
 * 模型引用提供者：基础域 {@code model} 声明，由持有引用表的业务域实现。
 *
 * <p>背景：删除模型前要列出「哪些知识库 / 智能体引用了它」。model 不能反向依赖
 * knowledge/agentmanagement，也不能直查对方表；由属主域实现本端口，返回已经算好
 * 绑定标签的引用，model 只做聚合与截断。</p>
 *
 * <p>契约：只返回 bindings 非空的引用；顺序按 {@code name ASC, id ASC}（与旧 SQL 一致）；
 * 入参 tenantId 由调用方给当前租户，实现方可再用 {@code TenantContext} 兜底。</p>
 */
public interface ModelReferenceProvider {

    /** 引用来源类别。model 按类别分别聚合 knowledgeBaseTotal / agentTotal。 */
    enum Kind {
        KNOWLEDGE_BASE,
        AGENT
    }

    Kind kind();

    List<Reference> references(long tenantId, String modelId);

    /** 一条引用：稳定 id、展示名、绑定标签（顺序固定，与旧错误 details 一致）。 */
    record Reference(String id, String name, List<String> bindings) {
        public Reference {
            bindings = List.copyOf(bindings);
        }
    }
}
