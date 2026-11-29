package com.ragagent.channel.domain;

import java.time.OffsetDateTime;

/**
 * 跨 agent 渠道列表投影行（{@code im_channels LEFT JOIN custom_agents}）：
 * 比 {@link ImChannelEntity} 多一个只读的 {@code agentName}，且不出 credentials。
 *
 * <p>用可变 POJO 承接 MyBatis 自动映射（列名 snake → 属性 camel，全局
 * {@code map-underscore-to-camel-case} 已开启）；不把查询投影塞回实体或 Map。</p>
 */
public class ChannelWithAgent {

    private String id;
    private Long tenantId;
    private String agentId;
    private String agentName;
    private String platform;
    private String name;
    private boolean enabled;
    private String mode;
    private String outputMode;
    private String sessionMode;
    private String botIdentity;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    public String getAgentName() {
        return agentName;
    }

    public void setAgentName(String agentName) {
        this.agentName = agentName;
    }

    public String getPlatform() {
        return platform;
    }

    public void setPlatform(String platform) {
        this.platform = platform;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getOutputMode() {
        return outputMode;
    }

    public void setOutputMode(String outputMode) {
        this.outputMode = outputMode;
    }

    public String getSessionMode() {
        return sessionMode;
    }

    public void setSessionMode(String sessionMode) {
        this.sessionMode = sessionMode;
    }

    public String getBotIdentity() {
        return botIdentity;
    }

    public void setBotIdentity(String botIdentity) {
        this.botIdentity = botIdentity;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
