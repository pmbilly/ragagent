package com.ragagent.knowledge.domain;

/**
 * 标签的引用计数（值对象）：知识引用数 + Chunk 引用数。
 *
 * <p>替代原先的 {@code long[]} 位置化返回——调用方不再靠 {@code [0]}/{@code [1]}
 * 解读语义；删除保护、统计输出都读具名字段。</p>
 */
public record KnowledgeTagReferenceCount(long knowledgeCount, long chunkCount) {

    /** 零引用（无知识引用、无 Chunk 引用）。 */
    public static final KnowledgeTagReferenceCount ZERO = new KnowledgeTagReferenceCount(0, 0);

    /** 是否存在任一引用（删除保护判据）。 */
    public boolean hasAnyReference() {
        return knowledgeCount > 0 || chunkCount > 0;
    }
}
