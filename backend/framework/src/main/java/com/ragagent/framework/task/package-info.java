/**
 * 平台任务面：事务性 outbox（{@code JobOutboxWriter} / {@code JobOutboxRepository}）、
 * JobRunr worker 的分派口（{@code OutboxTaskHandler}）与公共契约（{@code TaskQueue}）。
 *
 * <p>业务域只保留队列名、载荷序列化与 handler 薄适配；传输统一为 outbox → JobRunr：
 * 业务事务内写 outbox 行，relay 提交后投递 JobRunr，worker 分派回域 handler。
 * 各域队列接口继承 {@code TaskQueue} 取得命名与启停契约；投递方法保留自己的语义
 * （taskId / 重试上限 / 超时 / 延迟）。</p>
 */
package com.ragagent.framework.task;
