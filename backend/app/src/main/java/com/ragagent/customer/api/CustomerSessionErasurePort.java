package com.ragagent.customer.api;

/**
 * 客户会话擦除端口：删除客户时一并软删其 embed 会话与消息。
 *
 * <p>实现落在会话域（{@code session.adapter}）——客户域读不到 sessions/messages 表，
 * 跨能力种类只经本契约。</p>
 */
public interface CustomerSessionErasurePort {

    /**
     * 软删该客户名下全部会话及其消息。
     *
     * @param tenantId   租户
     * @param customerId 客户 id
     * @return 被软删的会话数（消息随会话一并软删）
     */
    int deleteSessions(long tenantId, String customerId);
}
