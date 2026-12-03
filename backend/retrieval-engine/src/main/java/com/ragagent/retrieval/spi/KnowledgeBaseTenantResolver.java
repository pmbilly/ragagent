package com.ragagent.retrieval.spi;

/**
 * 知识库租户解析（向量引擎的窄端口）。
 *
 * <p>背景：{@code embeddings.tenant_id} 的权威来源是 {@code knowledge_bases.tenant_id}。
 * 该表属于 knowledge 域，engine 不再直查；由 app/knowledge 实现本端口，engine 只问
 * 「这个 KB 的租户是多少」。KB ID 在 SPI 边界保持字符串（与 HTTP/API 一致），
 * 进入 JDBC 前由实现侧 {@code IdCodec} 解析。</p>
 *
 * <p>找不到 KB 必须抛错（fail-closed），不得返回 0/null 猜归属。</p>
 */
public interface KnowledgeBaseTenantResolver {

    long tenantOf(String knowledgeBaseId);
}
