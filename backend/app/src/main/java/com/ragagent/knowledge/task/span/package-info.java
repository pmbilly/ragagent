/**
 * 处理轨迹（span）的技术实现：{@code IngestSpanRecorder}（记录与 duration 缓存）、
 * {@code IngestSpanTree}（阶段依赖闭包与级联取消计算）、{@code SpanHeartbeat}
 * （root/stage 的 knowledge.updated_at 心跳）。
 *
 * <p>纯值对象 {@link com.ragagent.knowledge.domain.span.SpanRef} /
 * {@link com.ragagent.knowledge.domain.span.AttemptHandle} 留在 domain；本包承担
 * Repository/Spring 依赖，保持 domain 无技术实现。</p>
 */
package com.ragagent.knowledge.task.span;
