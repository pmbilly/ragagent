package com.ragagent.session.repository;

import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.session.domain.BucketUsage;
import com.ragagent.session.domain.TokenUsageBucket;
import com.ragagent.session.mapper.TokenUsageBucketMapper;
import java.time.OffsetDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * Token 用量桶仓储：原子累加（先 UPDATE，未命中再 INSERT，并发冲突回退 UPDATE）。
 *
 * <p>租户由 TenantLine/RLS 限定；本层不手写 tenant_id。</p>
 */
@Repository
public class TokenUsageBucketRepository {

    private final TokenUsageBucketMapper mapper;

    public TokenUsageBucketRepository(TokenUsageBucketMapper mapper) {
        this.mapper = mapper;
    }

    /** 累加一个窗口桶（一次调用只加 1 次请求计数）。 */
    public void add(Long tenantId, String subjectKey, Long customerId, String kind,
                    OffsetDateTime start, TokenUsage usage) {
        long prompt = usage.getPromptTokens();
        long completion = usage.getCompletionTokens();
        long total = usage.getTotalTokens();
        OffsetDateTime now = OffsetDateTime.now();
        String key = subjectKey == null ? "" : subjectKey;
        int updated = mapper.addToBucket(key, customerId, kind, start, prompt, completion, total, now);
        if (updated > 0) {
            return;
        }
        TokenUsageBucket bucket = new TokenUsageBucket();
        bucket.setTenantId(tenantId);
        bucket.setSubjectKey(key);
        bucket.setCustomerId(customerId);
        bucket.setBucketKind(kind);
        bucket.setBucketStart(start);
        bucket.setPromptTokens(prompt);
        bucket.setCompletionTokens(completion);
        bucket.setTotalTokens(total);
        bucket.setRequestCount(1);
        bucket.setUpdatedAt(now);
        try {
            mapper.insert(bucket);
        } catch (DuplicateKeyException e) {
            // 并发首写：赢家已插入，回退原子累加
            mapper.addToBucket(key, customerId, kind, start, prompt, completion, total, now);
        }
    }

    /** 窗口内累加值；{@code subjectKey=''} 即租户汇总。 */
    public BucketUsage usageSince(String subjectKey, String kind, OffsetDateTime since) {
        BucketUsage usage = mapper.usageSince(subjectKey == null ? "" : subjectKey, kind, since);
        return usage == null ? new BucketUsage() : usage;
    }
}
