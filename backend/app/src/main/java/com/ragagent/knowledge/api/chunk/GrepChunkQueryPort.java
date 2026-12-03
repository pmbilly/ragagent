package com.ragagent.knowledge.api.chunk;

import java.util.List;
import java.util.Map;

/**
 * grep 工具的知识检索端口（Task 8：session/agenttools 不再直查 chunks/knowledges）。
 *
 * <p>范围是旧 {@code AgentToolKbBackends.grepScopeClause} 的三类 OR 组合：knowledge id、
 * kb+tenant、kb+tenant+tag；正则方言（PG ~* / 通用 REGEXP / H2 REGEXP_LIKE）由实现选择。
 * 返回 500 条上限与原 SQL 一致。</p>
 */
public interface GrepChunkQueryPort {

    record GrepScope(List<String> knowledgeIds, List<TagTarget> tagTargets,
                     List<KbTarget> kbTargets) {
        public GrepScope {
            knowledgeIds = List.copyOf(knowledgeIds);
            tagTargets = List.copyOf(tagTargets);
            kbTargets = List.copyOf(kbTargets);
        }
    }

    record TagTarget(String knowledgeBaseId, long tenantId, List<String> tagIds) {
        public TagTarget {
            tagIds = List.copyOf(tagIds);
        }
    }

    record KbTarget(String knowledgeBaseId, long tenantId) {
    }

    /** grep 命中行：metadata 为原始 JSON 文本，标题来自 knowledges.title。 */
    record GrepHit(String id, String content, int chunkIndex, String knowledgeId,
                   String knowledgeBaseId, String chunkType, String metadata,
                   String knowledgeTitle) {
    }

    List<GrepHit> grep(GrepScope scope, List<String> patterns);

    /** knowledge_id → 该 knowledge 的 enabled chunk 数（count 回填）。 */
    Map<String, Integer> countEnabledChunks(List<String> knowledgeIds);

    /** knowledge_id → 标签 id 列表（SearchAuth 的 fetchTags）。 */
    Map<String, List<String>> tagIdsByKnowledgeIds(List<String> knowledgeIds);
}
