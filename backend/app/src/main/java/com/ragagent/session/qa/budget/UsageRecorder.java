package com.ragagent.session.qa.budget;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.auth.api.RiskControlConfig;
import com.ragagent.auth.api.RiskControlConfigPort;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.session.domain.TokenUsageBucket;
import com.ragagent.session.repository.TokenUsageBucketRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Token 用量统一记账：一次调用写租户汇总行 + 主体行（小时/日各一个桶），异步不阻塞流。
 *
 * <h2>口径</h2>
 * <ul>
 *   <li>主体行只在 {@code subject_key} 非空时写（匿名访客按 {@code visitor:...} 计入用户预算）；</li>
 *   <li>桶累加是单条 UPDATE 原子操作，多实例安全；写失败只记日志，不丢关键路径；</li>
 *   <li>跨阈值（80%/100%）落一条 {@code token.budget_threshold} 审计，同一
 *       (租户, 主体, 窗口, 阈值) 每实例只记一次（多实例部署可能各记一次，D14 只要求落库）。</li>
 * </ul>
 */
@Component
public class UsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(UsageRecorder.class);

    /** 告警阈值：80% 警告、100% 超限。 */
    private static final double[] THRESHOLDS = {0.8, 1.0};

    /** 供应商未上报 usage 时的兜底估算：每次成功调用按 4,000 tokens 计。 */
    public static final int DEFAULT_FALLBACK_TOTAL_TOKENS = 4000;
    /** 兜底估算的 prompt 部分。 */
    public static final int DEFAULT_FALLBACK_PROMPT_TOKENS = 3000;
    /** 拿不到回答文本时的 completion 部分。 */
    public static final int DEFAULT_FALLBACK_COMPLETION_TOKENS = 1000;

    private final TokenUsageBucketRepository buckets;
    private final RiskControlConfigPort riskControlConfig;
    private final AuditWritePort auditWritePort;
    private final Set<String> alerted = ConcurrentHashMap.newKeySet();

    public UsageRecorder(TokenUsageBucketRepository buckets,
                         RiskControlConfigPort riskControlConfig,
                         AuditWritePort auditWritePort) {
        this.buckets = buckets;
        this.riskControlConfig = riskControlConfig;
        this.auditWritePort = auditWritePort;
    }

    /**
     * 记一次模型调用的用量（异步；调用线程的租户/主体快照随任务重放）。
     *
     * @param source 调用面标签（qa / qa_nonstream / suggestion），仅用于日志
     */
    public void record(TokenUsage usage, String source) {
        record(usage, source, 0);
    }

    /**
     * 记一次模型调用的用量；供应商没有上报 usage 时按默认平均值兜底。
     *
     * @param source 调用面标签（qa / qa_nonstream），仅用于日志
     * @param completionChars 回答文本字符数；0 = 拿不到回答文本
     */
    public void record(TokenUsage usage, String source, int completionChars) {
        TokenUsage effective = effectiveUsage(usage, source, completionChars);
        if (effective == null) {
            return;
        }
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId <= 0) {
            return;
        }
        TokenSubjects.Subject subject = TokenSubjects.current();
        TenantContextSnapshot snapshot = TenantContextSnapshot.capture();
        final TokenUsage usageObject = effective;
        Thread.ofVirtual().name("token-usage-" + source).start(() -> TenantScope.run(snapshot, () -> {
            try {
                OffsetDateTime now = OffsetDateTime.now();
                write(tenantId, "", null, now, usageObject);
                if (!subject.key().isEmpty()) {
                    write(tenantId, subject.key(), subject.customerId(), now, usageObject);
                }
                checkThresholds(tenantId, subject.key());
            } catch (RuntimeException e) {
                log.warn("token usage recording failed (tenant={}, subject={})", tenantId,
                        subject.key(), e);
            }
        }));
    }

    /**
     * 供应商 usage 归一：total 缺失但 prompt/completion 有值时按两者之和计；
     * 完全缺失时按 4,000 tokens/次兜底（prompt 3,000 + completion 1,000，
     * 回答文本可得时 completion 按字符数/4 估算并取较大 total）。
     */
    private static TokenUsage effectiveUsage(TokenUsage usage, String source, int completionChars) {
        if (usage != null) {
            int prompt = usage.getPromptTokens();
            int completion = usage.getCompletionTokens();
            int total = Math.max(usage.getTotalTokens(), prompt + completion);
            if (total > 0) {
                usage.setTotalTokens(total);
                return usage;
            }
        }
        int completion = completionChars > 0
                ? Math.max(1, completionChars / 4) : DEFAULT_FALLBACK_COMPLETION_TOKENS;
        int prompt = DEFAULT_FALLBACK_PROMPT_TOKENS;
        int total = Math.max(DEFAULT_FALLBACK_TOTAL_TOKENS, prompt + completion);
        TokenUsage estimated = new TokenUsage();
        estimated.setPromptTokens(prompt);
        estimated.setCompletionTokens(completion);
        estimated.setTotalTokens(total);
        log.warn("[token-budget] usage missing; recording fallback estimate total={}, "
                + "prompt={}, completion={}, source={}", total, prompt, completion, source);
        return estimated;
    }

    private void write(long tenantId, String subjectKey, Long customerId, OffsetDateTime now,
                       TokenUsage usage) {
        buckets.add(tenantId, subjectKey, customerId, TokenUsageBucket.KIND_HOUR, startOfHour(now),
                usage);
        buckets.add(tenantId, subjectKey, customerId, TokenUsageBucket.KIND_DAY, startOfDay(now),
                usage);
    }

    private void checkThresholds(long tenantId, String subjectKey) {
        RiskControlConfig config = riskControlConfig.resolve();
        if (!config.enabled()) {
            return;
        }
        checkWindow(tenantId, subjectKey, TokenUsageBucket.KIND_HOUR,
                startOfHour(OffsetDateTime.now()), subjectKey.isEmpty()
                        ? config.tenantHourlyTokens() : config.userHourlyTokens());
        checkWindow(tenantId, subjectKey, TokenUsageBucket.KIND_DAY,
                startOfDay(OffsetDateTime.now()), subjectKey.isEmpty()
                        ? config.tenantDailyTokens() : config.userDailyTokens());
    }

    private void checkWindow(long tenantId, String subjectKey, String kind, OffsetDateTime start,
                             long limit) {
        if (limit <= 0) {
            return;
        }
        long used = buckets.usageSince(subjectKey, kind, start).getTotalTokens();
        for (double threshold : THRESHOLDS) {
            double ratio = (double) used / (double) limit;
            if (ratio < threshold) {
                continue;
            }
            String dedupe = tenantId + "|" + subjectKey + "|" + kind + "|" + threshold;
            if (!alerted.add(dedupe)) {
                continue;
            }
            auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                    tenantId, "", "", AuditAction.TOKEN_BUDGET_THRESHOLD, "token_budget",
                    subjectKey, "", "", "", "success",
                    "{\"subjectKey\":\"" + jsonEscape(subjectKey) + "\",\"window\":\"" + kind
                            + "\",\"threshold\":" + threshold + ",\"current\":" + used
                            + ",\"limit\":" + limit + "}"));
        }
    }

    /** 桶起点统一按 UTC 截断：多实例跨时区部署时桶键仍一致。 */
    private static OffsetDateTime startOfHour(OffsetDateTime now) {
        return now.withOffsetSameInstant(ZoneOffset.UTC)
                .withMinute(0).withSecond(0).withNano(0);
    }

    private static OffsetDateTime startOfDay(OffsetDateTime now) {
        return now.withOffsetSameInstant(ZoneOffset.UTC)
                .withHour(0).withMinute(0).withSecond(0).withNano(0);
    }

    private static String jsonEscape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
