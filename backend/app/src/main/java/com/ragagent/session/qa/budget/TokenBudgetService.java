package com.ragagent.session.qa.budget;

import com.ragagent.auth.api.RiskControlConfig;
import com.ragagent.auth.api.RiskControlConfigPort;
import com.ragagent.framework.error.BizException;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.domain.BucketUsage;
import com.ragagent.session.domain.TokenUsageBucket;
import com.ragagent.session.repository.TokenUsageBucketRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/**
 * Token 预算预检：请求进入模型调用前的早失败（429），覆盖租户与用户两维。
 *
 * <p>判据：当前小时/日桶用量 + 本次预估（prompt 估算 + 完成预留）&gt; 预算 → 拒绝。
 * 请求次数上限是可选第二道闸（D12），只在配置 &gt; 0 时生效。匿名访客同样按
 * {@code visitor:<channel>:<visitorId>} 计入用户预算。</p>
 *
 * <p>后台任务只检查租户维度（无用户主体）。</p>
 */
@Component
public class TokenBudgetService {

    /** 完成侧预留：请求体没有 maxTokens 时的保守估计。 */
    public static final int DEFAULT_COMPLETION_ALLOWANCE = 1024;

    private final TokenUsageBucketRepository buckets;
    private final RiskControlConfigPort riskControlConfig;

    public TokenBudgetService(TokenUsageBucketRepository buckets,
                              RiskControlConfigPort riskControlConfig) {
        this.buckets = buckets;
        this.riskControlConfig = riskControlConfig;
    }

    /** 交互式入口（QA / Agent / IM / embed）：租户 + 主体两维预检。 */
    public void checkInteractive(long tenantId, String promptText, int completionAllowance) {
        RiskControlConfig config = riskControlConfig.resolve(tenantId);
        if (!config.enabled()) {
            return;
        }
        TokenSubjects.Subject subject = TokenSubjects.current();
        long estimate = estimateTokens(promptText) + Math.max(0, completionAllowance);
        checkTokens("", config.tenantHourlyTokens(), config.tenantDailyTokens(), estimate);
        if (!subject.key().isEmpty()) {
            checkTokens(subject.key(), config.userHourlyTokens(),
                    config.userDailyTokens(), estimate);
            checkRequests(subject.key(), config.userHourlyRequests(),
                    config.userDailyRequests());
        }
    }

    /** 后台任务入口：只检查租户维度（当前用量已达上限即拒绝）。 */
    public void checkBackground(long tenantId) {
        RiskControlConfig config = riskControlConfig.resolve(tenantId);
        if (!config.enabled()) {
            return;
        }
        checkTokens("", config.tenantHourlyTokens(), config.tenantDailyTokens(), 0);
    }

    private void checkTokens(String subjectKey, long hourLimit, long dayLimit,
                             long estimate) {
        if (hourLimit > 0) {
            long used = usage(subjectKey, TokenUsageBucket.KIND_HOUR, startOfHour()).getTotalTokens();
            if (used + estimate > hourLimit) {
                throw exceeded();
            }
        }
        if (dayLimit > 0) {
            long used = usage(subjectKey, TokenUsageBucket.KIND_DAY, startOfDay()).getTotalTokens();
            if (used + estimate > dayLimit) {
                throw exceeded();
            }
        }
    }

    private void checkRequests(String subjectKey, long hourLimit, long dayLimit) {
        if (hourLimit > 0) {
            long used = usage(subjectKey, TokenUsageBucket.KIND_HOUR, startOfHour()).getRequestCount();
            if (used + 1 > hourLimit) {
                throw exceeded();
            }
        }
        if (dayLimit > 0) {
            long used = usage(subjectKey, TokenUsageBucket.KIND_DAY, startOfDay()).getRequestCount();
            if (used + 1 > dayLimit) {
                throw exceeded();
            }
        }
    }

    private BucketUsage usage(String subjectKey, String kind, OffsetDateTime start) {
        return buckets.usageSince(subjectKey, kind, start);
    }

    private static long estimateTokens(String promptText) {
        if (promptText == null || promptText.isEmpty()) {
            return 1;
        }
        return Math.max(1, (promptText.length() + 3) / 4);
    }

    private static BizException exceeded() {
        return BizException.of(SessionCode.TOKEN_BUDGET_EXCEEDED, 429);
    }

    private static OffsetDateTime startOfHour() {
        return OffsetDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0);
    }

    private static OffsetDateTime startOfDay() {
        return OffsetDateTime.now(ZoneOffset.UTC).withHour(0).withMinute(0).withSecond(0).withNano(0);
    }
}
