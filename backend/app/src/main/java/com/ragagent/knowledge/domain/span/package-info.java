/**
 * 处理轨迹（span）的纯值对象 {@code SpanRef}/{@code AttemptHandle} 与记录契约
 * {@code SpanRecorder}。
 *
 * <p>不依赖 Spring、Repository、Executor 或 JDBC。记录的持久化、依赖树级联与心跳位于
 * {@code com.ragagent.knowledge.task.span}（{@code IngestSpanRecorder} /
 * {@code IngestSpanTree} / {@code SpanHeartbeat}）。</p>
 */
package com.ragagent.knowledge.domain.span;
