package com.ragagent.channel.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.time.OffsetDateTime;

/**
 * IM 渠道。
 *
 * <h2>落库行为清单</h2>
 * <ol>
 *   <li><b>创建钩子</b>：{@code id bigint}（自定义 @Insert 需显式 IdWorker）；mode 兜底（webhook:
 *       mattermost/yunzhijia，其余 websocket）；output_mode 兜底 stream；session_mode
 *       兜底 user；session_mode 非法（非 user/thread）→ 创建失败 → 500
 *       "failed to create channel"；bot_identity 重算。</li>
 *   <li><b>保存钩子</b>：session_mode 兜底+校验、bot_identity
 *       重算——update/toggle 每次全量保存都触发。</li>
 *   <li><b>软删除</b>：显式 {@code deleted_at IS NULL}（不用 @TableLogic）。</li>
 *   <li><b>唯一索引</b> idx_im_channels_bot_identity（部分索引，deleted_at IS NULL AND
 *       bot_identity != ''）——迁移为准；应用层靠 checkDuplicateBot 先查（409 文案）。</li>
 *   <li><b>credentials 是 jsonb 且落库加密</b>：{@link ImCredentialsTypeHandler} 写前包成
 *       {@code {"enc":"enc:v1:..."}}（列必须是合法 JSON），读取时解密回原文；
 *       历史明文行宽容读取，下次写回自动转密文。</li>
 * </ol>
 */
@TableName(value = "im_channels", autoResultMap = true)
public class ImChannelEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ChannelIdStringSerializer.class)
    private Long id;

    private Long tenantId;

    private String agentId;

    private String platform;

    private String name;

    private boolean enabled;

    private String mode;

    private String outputMode;

    @JsonSerialize(using = ChannelIdStringSerializer.class)
    private Long knowledgeBaseId;

    private String botIdentity;

    private String sessionMode;

    @TableField(value = "credentials", typeHandler = ImCredentialsTypeHandler.class)
    private String credentials;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @JsonIgnore
    private OffsetDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }
    public String getPlatform() { return platform; }
    public void setPlatform(String platform) { this.platform = platform; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getOutputMode() { return outputMode; }
    public void setOutputMode(String outputMode) { this.outputMode = outputMode; }
    public Long getKnowledgeBaseId() { return knowledgeBaseId; }
    public void setKnowledgeBaseId(Long knowledgeBaseId) { this.knowledgeBaseId = knowledgeBaseId; }
    public String getBotIdentity() { return botIdentity; }
    public void setBotIdentity(String botIdentity) { this.botIdentity = botIdentity; }
    public String getSessionMode() { return sessionMode; }
    public void setSessionMode(String sessionMode) { this.sessionMode = sessionMode; }
    public String getCredentials() { return credentials; }
    public void setCredentials(String credentials) { this.credentials = credentials; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    public OffsetDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(OffsetDateTime deletedAt) { this.deletedAt = deletedAt; }
}
