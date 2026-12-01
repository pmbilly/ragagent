/**
 * 知识库 · 端口实现（11 个）：ChunkPort / KnowledgeCatalog / KnowledgeBaseCatalog /
 * KnowledgeBaseLookup / KnowledgeFinalize / KnowledgeIngest / KnowledgeChunkPipeline /
 * DocumentChunking / EmbeddingModel / DocReaderParse / DocReaderAdmin 的适配器。
 *
 * <p>目录类窄端口按能力一一对齐：{@code KnowledgeEntryReadAdapter} /
 * {@code ChunkFaqReadAdapter} / {@code KnowledgeBaseReadAdapter} /
 * {@code KnowledgeBaseWriteAdapter} / {@code KnowledgeIngestLookupAdapter} /
 * {@code KnowledgeContentWriteAdapter} / {@code KnowledgeDeleteAdapter}。</p>
 *
 * <p>依赖 {@code contract}、{@code platform}、{@code knowledge}。</p>
 */
package com.ragagent.knowledge.adapter;
