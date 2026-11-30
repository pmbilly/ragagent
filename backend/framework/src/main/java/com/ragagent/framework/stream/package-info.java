/**
 * 共享流类型（会话/控制器与模型运行时共用）：流管理器、流事件批次、跨进程回放载荷。
 *
 * <p>模型调用专用的 {@code QueuedChatStream}/{@code SyncChatStream} 留在
 * {@code modelruntime.stream}；本包不依赖任何引擎实现。</p>
 */
package com.ragagent.framework.stream;
