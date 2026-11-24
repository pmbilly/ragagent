package com.ragagent.session.mapper;

import java.time.OffsetDateTime;

/**
 * 按客户聚合的会话/消息统计行（{@code SessionMapper.selectActivityByCustomers} 的返回）。
 */
public class CustomerActivityRow {

    private String customerId;

    private int sessionCount;

    private long messageCount;

    private OffsetDateTime lastActiveAt;

    public String getCustomerId() {
        return customerId;
    }

    public void setCustomerId(String customerId) {
        this.customerId = customerId;
    }

    public int getSessionCount() {
        return sessionCount;
    }

    public void setSessionCount(int sessionCount) {
        this.sessionCount = sessionCount;
    }

    public long getMessageCount() {
        return messageCount;
    }

    public void setMessageCount(long messageCount) {
        this.messageCount = messageCount;
    }

    public OffsetDateTime getLastActiveAt() {
        return lastActiveAt;
    }

    public void setLastActiveAt(OffsetDateTime lastActiveAt) {
        this.lastActiveAt = lastActiveAt;
    }
}
