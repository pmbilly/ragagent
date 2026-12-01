/**
 * 分块面：分块的编辑、抽取与读取。
 *
 * <p>成员：{@code ChunkEditService}（编辑/重生成）、{@code ChunkExtractService}（图抽取 fan-out 的消费者）、
 * {@code ChunkReadService}（摘要重载等只读取行）、{@code ChunkQuestionService}（分块问题生成与落库，
 * 对富化面只经 {@code domain.ChunkQuestionPort} 端口反查）。</p>
 *
 * <p><b>依赖方向</b>：本包只指向 {@code service}、{@code service.enrichment} 与
 * {@code domain}；不依赖任何门面。</p>
 */
package com.ragagent.knowledge.service.chunk;
