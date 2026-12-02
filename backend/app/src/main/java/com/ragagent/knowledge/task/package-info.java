/**
 * 知识库异步任务：队列与执行两个子包。
 *
 * <ul>
 *   <li>{@code queue/}：解析/问题生成队列、进度与导入任务存储（Redis 与 InProcess 双实现）；</li>
 *   <li>{@code ingest/}：解析主链路（Pipeline/Worker/Stage/Writer/文本与媒体处理）；</li>
 *   <li>{@code span/}：入库链路观测（保持不动）。</li>
 * </ul>
 *
 * <p>装配在 {@code knowledge.config}。</p>
 */
package com.ragagent.knowledge.task;
