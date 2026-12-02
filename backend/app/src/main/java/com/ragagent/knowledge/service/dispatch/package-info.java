/**
 * service 侧的任务派发支持：任务运行器、进度存储端口、任务 id 编码与子任务排空。
 *
 * <p>任务队列/worker 在 {@code knowledge.task.queue} 与 {@code knowledge.task.ingest}；
 * service 依赖本包（不直连边界层 {@code task}）。</p>
 */
package com.ragagent.knowledge.service.dispatch;
