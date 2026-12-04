package com.ragagent.framework.task;

/** outbox 任务分派口：relay 只认 job_type，域侧各自实现执行。 */
public interface OutboxTaskHandler {

    /** 与 {@code job_outbox.job_type} 一致。 */
    String type();

    /** 在 JobRunr worker 线程执行；调用方已设置租户上下文；terminal = 最后一次尝试。 */
    void handle(long outboxId, long tenantId, String payload, boolean terminal);
}
