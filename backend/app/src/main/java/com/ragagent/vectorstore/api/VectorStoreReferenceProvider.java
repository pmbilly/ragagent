package com.ragagent.vectorstore.api;

/**
 * 向量库引用提供者：vectorstore 域声明，knowledge 实现。
 *
 * <p>删除向量库前统计还绑定着的知识库数（{@code knowledge_bases.vector_store_id}）。
 * 表属主是 knowledge，vectorstore 不再直查。</p>
 */
public interface VectorStoreReferenceProvider {

    /** 当前租户下绑定到该向量库的未软删知识库数；租户范围由 TenantLine/RLS 承担。 */
    long countBoundKnowledgeBases(String vectorStoreId);
}
