package com.ragagent.config;

import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.task.JobOutboxRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jobrunr.scheduling.JobBuilder;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * outbox → JobRunr 中继：业务提交后由本 Bean 把 pending 行投递为 JobRunr job。
 *
 * <p>1 秒轮询；at-least-once（先 enqueue 后 markSent，崩溃最多重复，handler 幂等）。
 * 只取 {@code not_before <= now()} 的行。扫描/标记都在 {@link TenantSystemScope} 下，
 * 以跨租户读取；worker 侧再恢复租户。</p>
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
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "job-outbox-relay");
        thread.setDaemon(true);
        return thread;
    });

    public JobOutboxRelay(JobOutboxRepository repository,
                          ObjectProvider<JobRequestScheduler> schedulerProvider) {
        this.repository = repository;
        this.schedulerProvider = schedulerProvider;
    }

    @PostConstruct
    public void start() {
        executor.scheduleWithFixedDelay(this::drain, 1, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    /** 单轮：读 pending（system scope）→ enqueue → markSent / markFailed。 */
    void drain() {
        JobRequestScheduler scheduler = schedulerProvider.getIfAvailable();
        if (scheduler == null) {
            return;
        }
        try {
            TenantSystemScope.run("job-outbox-relay", () -> {
                List<JobOutboxRepository.Pending> rows = repository.pending(BATCH);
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
                                .withName(row.jobType())
                                .withLabels(labels)
                                .withAmountOfRetries(row.maxRetries())
                                .withJobRequest(new OutboxJobRequest(row.id(), row.tenantId(),
                                        row.jobType(), row.payload(), row.maxRetries())));
                        repository.markDispatched(row.id());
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
}
