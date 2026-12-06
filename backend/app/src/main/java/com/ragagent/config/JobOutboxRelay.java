package com.ragagent.config;

import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.task.JobOutboxRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jobrunr.scheduling.JobBuilder;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * outbox → JobRunr 中继：业务提交后由本 Bean 把 pending 行投递为 JobRunr job。
 *
 * <p>1 秒轮询；at-least-once（领取即置 dispatched，崩溃最多重复，handler 幂等）。
 * 只取 {@code not_before <= now()} 的行。扫描/标记都在 {@link TenantSystemScope} 下，
 * 以跨租户读取；worker 侧再恢复租户。</p>
 *
 * <p><b>多副本</b>：每轮先回收过期租约，再用 {@code SKIP LOCKED} 原子领取——两个中继
 * 并发跑不会拿到同一批行，因此 worker 侧可以多副本，不必靠选主限制成单点。</p>
 *
 * <p><b>为什么用 {@link ObjectProvider} 而不是 {@code @ConditionalOnBean}</b>：
 * 普通 {@code @Component} 的 Condition 在组件扫描期求值，早于 JobRunr 自动配置注册
 * {@code JobRequestScheduler} ⇒ 条件恒为 false，relay 从未创建（outbox 只进不出）。
 * 改为运行期按需取 Bean：无 JobRunr 的测试档每轮直接跳过。</p>
 */
@Component
@ConditionalOnProperty(prefix = "jobrunr.job-scheduler", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class JobOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(JobOutboxRelay.class);
    private static final int BATCH = 100;
    private static final int MAX_ATTEMPTS = 5;

    private final JobOutboxRepository repository;
    private final ObjectProvider<JobRequestScheduler> schedulerProvider;

    /**
     * 领取租约（分钟）：超过该时长仍停在 dispatched 且未 sent 的行视为中继崩溃，退回 pending 重投。
     *
     * <p>必须大于单任务 P99——否则健康任务被误回收，回收出来的副本会与仍在跑的原任务并发，
     * 反而制造重复（{@code isSent} 前置只拦得住"已收口"的重复）。大文档入库/整库 wiki 生成
     * 动辄十几分钟，故默认 30 分钟；代价是崩溃后最长一个租约周期才补投。</p>
     */
    private final int dispatchLeaseMinutes;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "job-outbox-relay");
        thread.setDaemon(true);
        return thread;
    });

    public JobOutboxRelay(JobOutboxRepository repository,
                          ObjectProvider<JobRequestScheduler> schedulerProvider,
                          @Value("${ragagent.outbox.dispatch-lease-minutes:30}") int dispatchLeaseMinutes) {
        this.repository = repository;
        this.schedulerProvider = schedulerProvider;
        this.dispatchLeaseMinutes = dispatchLeaseMinutes;
    }

    @PostConstruct
    public void start() {
        executor.scheduleWithFixedDelay(this::drain, 1, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    /** 单轮：回收过期租约 → 原子领取 → enqueue（失败走 markFailed）。 */
    void drain() {
        JobRequestScheduler scheduler = schedulerProvider.getIfAvailable();
        if (scheduler == null) {
            return;
        }
        try {
            TenantSystemScope.run("job-outbox-relay", () -> {
                int reclaimed = repository.reclaimExpired(
                        OffsetDateTime.now().minusMinutes(dispatchLeaseMinutes));
                if (reclaimed > 0) {
                    log.warn("outbox reclaimed {} expired dispatch leases", reclaimed);
                }
                List<JobOutboxRepository.Pending> rows = repository.claim(BATCH);
                for (JobOutboxRepository.Pending row : rows) {
                    try {
                        // JobRunr 上限 3 个标签；类型由 job 名承载，标签只留租户与去重键。
                        List<String> labels = new ArrayList<>(3);
                        labels.add("outbox");
                        labels.add("tenant:" + row.tenantId());
                        if (row.dedupeKey() != null && !row.dedupeKey().isBlank()) {
                            labels.add("dedupe:" + row.dedupeKey());
                        }
                        scheduler.create(JobBuilder.aJob()
                                .withId(jobIdFor(row.id()))
                                .withName(row.jobType())
                                .withLabels(labels)
                                .withAmountOfRetries(row.maxRetries())
                                .withJobRequest(new OutboxJobRequest(row.id(), row.tenantId(),
                                        row.jobType(), row.payload(), row.maxRetries())));
                        // 领取时已是 dispatched，成功路径不再改状态；收口由 handler 的 markSent 完成。
                    } catch (RuntimeException e) {
                        log.warn("outbox enqueue failed: id={} type={}", row.id(), row.jobType(), e);
                        repository.markFailed(row.id(), e.getMessage(), MAX_ATTEMPTS);
                    }
                }
            });
        } catch (RuntimeException e) {
            log.warn("outbox relay tick failed", e);
        }
    }

    /**
     * 由 outbox 行 id 派生确定性的 JobRunr job id。
     *
     * <p>第二道防线：租约回收会把"中继已入队但崩溃"的行重投一次，若原任务仍在跑就会并发重复。
     * 同 id 再入队时 JobRunr 直接忽略（9.0.1 实测：{@code enqueue}/{@code create} 均不抛异常、
     * 表内仍 1 行），因此重复投递不会产生第二个 job。</p>
     */
    static UUID jobIdFor(long outboxId) {
        return UUID.nameUUIDFromBytes(("job_outbox:" + outboxId).getBytes(StandardCharsets.UTF_8));
    }
}
