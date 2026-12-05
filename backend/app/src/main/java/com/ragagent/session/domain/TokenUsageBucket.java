package com.ragagent.session.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * Token 用量桶：{@code (tenant, subject_key, hour|day, bucket_start)} 一行，原子累加。
 *
 * <p>{@code subject_key=''} 是租户汇总行；其余按主体（customer / im_user / visitor / web_user）。
 * A 类租户表：租户由 TenantLine/RLS 限定。</p>
 */
@TableName("token_usage_buckets")
public class TokenUsageBucket {

    public static final String KIND_HOUR = "hour";
    public static final String KIND_DAY = "day";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String subjectKey;

    private Long customerId;

    private String bucketKind;

    private OffsetDateTime bucketStart;

    private Long promptTokens;

    private Long completionTokens;

    private Long totalTokens;

    private Integer requestCount;

    private OffsetDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getSubjectKey() {
        return subjectKey;
    }

    public void setSubjectKey(String subjectKey) {
        this.subjectKey = subjectKey;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public void setCustomerId(Long customerId) {
        this.customerId = customerId;
    }

    public String getBucketKind() {
        return bucketKind;
    }

    public void setBucketKind(String bucketKind) {
        this.bucketKind = bucketKind;
    }

    public OffsetDateTime getBucketStart() {
        return bucketStart;
    }

    public void setBucketStart(OffsetDateTime bucketStart) {
        this.bucketStart = bucketStart;
    }

    public Long getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Long promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Long getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Long completionTokens) {
        this.completionTokens = completionTokens;
    }

    public Long getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Long totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Integer getRequestCount() {
        return requestCount;
    }

    public void setRequestCount(Integer requestCount) {
        this.requestCount = requestCount;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
