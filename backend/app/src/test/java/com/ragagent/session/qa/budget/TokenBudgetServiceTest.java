package com.ragagent.session.qa.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.auth.api.RiskControlConfig;
import com.ragagent.auth.system.service.SystemSettingService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.framework.tenant.EmbedIdentity;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.domain.BucketUsage;
import com.ragagent.session.domain.TokenUsageBucket;
import com.ragagent.session.repository.TokenUsageBucketRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Token 账本 + 预算预检 + 异步记账：桶累加、边界 429、匿名访客主体、停用不拦。
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class TokenBudgetServiceTest {

    private static final long TENANT = 30001L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TokenUsageBucketRepository buckets;
    @Autowired
    private TokenBudgetService budget;
    @Autowired
    private SystemSettingService settings;
    @Autowired
    private UsageRecorder recorder;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        jdbc.update("INSERT INTO tenants (id, name, business) VALUES (?, 'risk-t', '')", TENANT);
        bindWebUser();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static void bindWebUser() {
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("1"), "admin", false, "1", false);
    }

    private void addTenantUsage(long tokens) {
        buckets.add(TENANT, "", null, TokenUsageBucket.KIND_HOUR, startOfHour(), usageOf(tokens));
        buckets.add(TENANT, "", null, TokenUsageBucket.KIND_DAY, startOfDay(), usageOf(tokens));
    }

    private static TokenUsage usageOf(long total) {
        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens((int) total);
        usage.setTotalTokens((int) total);
        return usage;
    }

    @Test
    void bucketsAccumulateAndStaySeparatedBySubject() {
        addTenantUsage(100);
        addTenantUsage(50);
        TokenUsage subjectUsage = new TokenUsage();
        subjectUsage.setPromptTokens(7);
        subjectUsage.setCompletionTokens(3);
        subjectUsage.setTotalTokens(10);
        buckets.add(TENANT, "customer:42", 42L, TokenUsageBucket.KIND_HOUR, startOfHour(),
                subjectUsage);

        assertThat(buckets.usageSince("", TokenUsageBucket.KIND_HOUR, startOfHour()).getTotalTokens())
                .isEqualTo(150);
        assertThat(buckets.usageSince("", TokenUsageBucket.KIND_HOUR, startOfHour()).getRequestCount())
                .isEqualTo(2);
        assertThat(buckets.usageSince("customer:42", TokenUsageBucket.KIND_HOUR, startOfHour())
                .getTotalTokens()).isEqualTo(10);
    }

    @Test
    void tenantBudgetAllowsBoundaryAndRejectsOverflow() {
        configure(new RiskControlConfig(true, 1000, 0, 0, 0, 0, 0));
        addTenantUsage(900);

        // 估算 100 tokens（400 字符 / 4）+ 0 预留 → 恰好 1000，放行
        budget.checkInteractive(TENANT, "x".repeat(400), 0);
        // 估算 125 → 1025 > 1000，拒绝
        assertThatThrownBy(() -> budget.checkInteractive(TENANT, "x".repeat(500), 0))
                .isInstanceOf(BizException.class);
    }

    @Test
    void anonymousVisitorCountsAgainstUserBudget() {
        configure(new RiskControlConfig(true, 0, 0, 500, 0, 0, 0));
        TenantContext.set(TENANT, new TenantContext.Principal(
                        TenantContext.PrincipalTypes.EMBED_SESSION, TENANT + ":7:s-1"),
                "viewer", false, "embed-7", false);
        TenantContext.setEmbedIdentity(new EmbedIdentity("v-1", ""));
        buckets.add(TENANT, "visitor:7:v-1", null, TokenUsageBucket.KIND_HOUR, startOfHour(),
                usageOf(450));

        assertThatThrownBy(() -> budget.checkInteractive(TENANT, "x".repeat(400), 0))
                .isInstanceOf(BizException.class);
    }

    @Test
    void disabledConfigNeverThrows() {
        configure(new RiskControlConfig(false, 1, 1, 1, 1, 1, 1));
        addTenantUsage(10_000);

        budget.checkInteractive(TENANT, "x".repeat(4000), 4096);
    }

    @Test
    void recorderWritesTenantAndSubjectRows() throws Exception {
        configure(new RiskControlConfig(true, 5000, 5000, 5000, 5000, 0, 0));
        TenantContext.set(TENANT, new TenantContext.Principal(
                        TenantContext.PrincipalTypes.CUSTOMER, "42"),
                "viewer", false, "customer:42", false);

        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens(120);
        usage.setCompletionTokens(30);
        usage.setTotalTokens(150);
        recorder.record(usage, "test");

        AtomicReference<Long> tenantTotal = new AtomicReference<>(0L);
        AtomicReference<Long> subjectTotal = new AtomicReference<>(0L);
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            tenantTotal.set(buckets.usageSince("", TokenUsageBucket.KIND_HOUR, startOfHour())
                    .getTotalTokens());
            subjectTotal.set(buckets.usageSince("customer:42", TokenUsageBucket.KIND_HOUR,
                    startOfHour()).getTotalTokens());
            if (tenantTotal.get() == 150 && subjectTotal.get() == 150) {
                break;
            }
            Thread.sleep(50);
        }

        assertThat(tenantTotal.get()).isEqualTo(150);
        assertThat(subjectTotal.get()).isEqualTo(150);
        assertThat(jdbc.queryForObject("SELECT MAX(customer_id) FROM token_usage_buckets "
                + "WHERE subject_key = 'customer:42'", Long.class)).isEqualTo(42L);
    }

    @Test
    void recorderFallsBackToDefaultAverageWhenUsageMissing() throws Exception {
        recorder.record(null, "test", 400);
        AtomicReference<Long> tenantTotal = new AtomicReference<>(0L);
        AtomicReference<Long> requests = new AtomicReference<>(0L);
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            BucketUsage usage = buckets.usageSince("", TokenUsageBucket.KIND_HOUR, startOfHour());
            tenantTotal.set(usage.getTotalTokens());
            requests.set(usage.getRequestCount());
            if (tenantTotal.get() == UsageRecorder.DEFAULT_FALLBACK_TOTAL_TOKENS
                    && requests.get() == 1L) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(tenantTotal.get()).isEqualTo(UsageRecorder.DEFAULT_FALLBACK_TOTAL_TOKENS);
        assertThat(requests.get()).isEqualTo(1L);
    }

    @Test
    void recorderNormalizesTotalFromPromptAndCompletion() throws Exception {
        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens(10);
        usage.setCompletionTokens(5);
        recorder.record(usage, "test");

        AtomicReference<Long> tenantTotal = new AtomicReference<>(0L);
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            tenantTotal.set(buckets.usageSince("", TokenUsageBucket.KIND_HOUR, startOfHour())
                    .getTotalTokens());
            if (tenantTotal.get() == 15L) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(tenantTotal.get()).isEqualTo(15L);
    }

    private void configure(RiskControlConfig config) {
        var mapper = JsonMappers.lenient();
        settings.update("risk_control.enabled", mapper.valueToTree(config.enabled()));
        settings.update("risk_control.tenant_hourly_tokens",
                mapper.valueToTree(config.tenantHourlyTokens()));
        settings.update("risk_control.tenant_daily_tokens",
                mapper.valueToTree(config.tenantDailyTokens()));
        settings.update("risk_control.user_hourly_tokens",
                mapper.valueToTree(config.userHourlyTokens()));
        settings.update("risk_control.user_daily_tokens",
                mapper.valueToTree(config.userDailyTokens()));
        settings.update("risk_control.user_hourly_requests",
                mapper.valueToTree(config.userHourlyRequests()));
        settings.update("risk_control.user_daily_requests",
                mapper.valueToTree(config.userDailyRequests()));
    }

    private static OffsetDateTime startOfHour() {
        return OffsetDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0);
    }

    private static OffsetDateTime startOfDay() {
        return OffsetDateTime.now(ZoneOffset.UTC).withHour(0).withMinute(0).withSecond(0).withNano(0);
    }
}
