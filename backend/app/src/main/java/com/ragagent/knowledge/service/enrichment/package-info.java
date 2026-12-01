/**
 * 富化面：处理管线完成后的 LLM 富化——摘要与问题生成。
 *
 * <p>成员：{@code KnowledgeSummaryService}（知识摘要的触发、逐块生成与落库）、
 * {@code QuestionGenerationService}（分块问题生成任务的消费者，{@code implements}
 * {@code domain.QuestionGenerationConsumer}，对分块面只经 {@code domain.ChunkQuestionPort} 端口反查）。</p>
 *
 * <p><b>依赖方向</b>：{@code management → enrichment} 与 {@code enrichment → service}
 * （访问助手 / 文件服务 / 端口），均为单向，SCC 不扩大。</p>
 */
package com.ragagent.knowledge.service.enrichment;
