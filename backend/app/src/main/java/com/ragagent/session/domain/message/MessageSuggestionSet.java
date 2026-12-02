package com.ragagent.session.domain.message;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.ragagent.channel.api.SuggestionItem;
import com.ragagent.session.domain.SuggestionItemListTypeHandler;
import com.ragagent.session.support.SessionIdStringSerializer;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 一条助手消息 + 一套生效 agent 配置的**生成/缓存记录**。
 *
 * <h2>落库隐式行为清单</h2>
 * <ol>
 *   <li><b>插入前</b>：ID 为空时才生成 UUID（**不是**无条件覆盖），
 *       并把 null 的 {@code Questions} 置为空列表。注意与 Session/Message 的
 *       "无条件覆盖"不同，这里保留调用方传入的 ID。</li>
 *   <li><b>无软删除列</b>：本表没有 {@code DeletedAt}，仓储的 Delete 是**硬删**。</li>
 *   <li><b>唯一索引</b>：{@code (tenant_id, assistant_message_id, placement, config_hash, locale)}
 *       是 UNIQUE（迁移里名为 idx_message_suggestion_sets_cache_key）——
 *       {@code AcquireGeneration} 的 ON CONFLICT DO NOTHING 就靠它。</li>
 * </ol>
 */
@TableName(value = "message_suggestion_sets", autoResultMap = true)
public class MessageSuggestionSet {

    public static final String PLACEMENT_AFTER_ANSWER = "after_answer";

    public static final String STATUS_GENERATING = "generating";
    public static final String STATUS_READY = "ready";
    public static final String STATUS_SUPPRESSED = "suppressed";
    public static final String STATUS_FAILED = "failed";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = SessionIdStringSerializer.class)
    private Long id;

    private Long tenantId;

    @JsonSerialize(using = SessionIdStringSerializer.class)
    private Long sessionId;

    @JsonSerialize(using = SessionIdStringSerializer.class)
    private Long assistantMessageId;

    private String agentId = "";

    /** **不进 JSON**。 */
    @TableField("agent_tenant_id")
    @JsonIgnore
    private long agentTenantId;

    private String placement = "";

    private String configHash = "";

    private String locale = "";

    private String status = "";

    private boolean allowRegenerate;

    private String suppressionReason = "";

    /** **恒输出**：序列化不省略该字段；null 在落库前经 {@link #normalizeForInsert()} 兜底成 {@code []}。 */
    @TableField(value = "questions", typeHandler = SuggestionItemListTypeHandler.class)
    private List<SuggestionItem> questions;

    @JsonSerialize(using = SessionIdStringSerializer.class)
    private Long modelId;

    private int promptTokens;

    private int completionTokens;

    private long latencyMs;

    private String errorCode = "";

    /** 生成租约。**不进 JSON**。 */
    @JsonIgnore
    private OffsetDateTime leaseUntil;

    private OffsetDateTime generatedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    public MessageSuggestionSet() {
    }

    /** 落库前兜底：ID **为空时**才生成（保留调用方传入的值）。 */
    public void normalizeForInsert() {
        if (id == null) {
            id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        }
        if (questions == null) {
            questions = new java.util.ArrayList<>();
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long v) {
        this.id = v;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long v) {
        this.tenantId = v;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long v) {
        this.sessionId = v;
    }

    public Long getAssistantMessageId() {
        return assistantMessageId;
    }

    public void setAssistantMessageId(Long v) {
        this.assistantMessageId = v;
    }

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String v) {
        this.agentId = v == null ? "" : v;
    }

    public long getAgentTenantId() {
        return agentTenantId;
    }

    public void setAgentTenantId(long v) {
        this.agentTenantId = v;
    }

    public String getPlacement() {
        return placement;
    }

    public void setPlacement(String v) {
        this.placement = v == null ? "" : v;
    }

    public String getConfigHash() {
        return configHash;
    }

    public void setConfigHash(String v) {
        this.configHash = v == null ? "" : v;
    }

    public String getLocale() {
        return locale;
    }

    public void setLocale(String v) {
        this.locale = v == null ? "" : v;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String v) {
        this.status = v == null ? "" : v;
    }

    public boolean isAllowRegenerate() {
        return allowRegenerate;
    }

    public void setAllowRegenerate(boolean v) {
        this.allowRegenerate = v;
    }

    public String getSuppressionReason() {
        return suppressionReason;
    }

    public void setSuppressionReason(String v) {
        this.suppressionReason = v;
    }

    public List<SuggestionItem> getQuestions() {
        return questions;
    }

    public void setQuestions(List<SuggestionItem> v) {
        this.questions = v;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long v) {
        this.modelId = v;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(int v) {
        this.promptTokens = v;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(int v) {
        this.completionTokens = v;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(long v) {
        this.latencyMs = v;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String v) {
        this.errorCode = v;
    }

    public OffsetDateTime getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(OffsetDateTime v) {
        this.leaseUntil = v;
    }

    public OffsetDateTime getGeneratedAt() {
        return generatedAt;
    }

    public void setGeneratedAt(OffsetDateTime v) {
        this.generatedAt = v;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime v) {
        this.createdAt = v;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime v) {
        this.updatedAt = v;
    }
}
