/**
 * 知识库 · 端口实现（18 个）：ChunkPort / ChunkQueryPort / KnowledgeSearchSource /
 * KnowledgeBaseCatalogPort / KnowledgeBaseLookup / KnowledgeFinalizePort / KnowledgeIngest /
 * DocumentChunkingPort / EmbeddingModelPort / DocReaderParsePort / DocReaderAdminPort 的适配器，
 * 外加下方 7 个目录类窄端口。
 *
 * <p>目录类窄端口按能力一一对齐：{@code KnowledgeEntryReadAdapter} /
 * {@code ChunkFaqReadAdapter} / {@code KnowledgeBaseReadAdapter} /
 * {@code KnowledgeBaseWriteAdapter} / {@code KnowledgeIngestLookupAdapter} /
 * {@code KnowledgeContentWriteAdapter} / {@code KnowledgeDeleteAdapter}。</p>
 *
 * <p>依赖 {@code contract}、{@code platform}、{@code knowledge}。</p>
 */
package com.ragagent.knowledge.adapter;
