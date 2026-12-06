package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.config.OutboxJobRequest;
import com.ragagent.config.OutboxJobRequestHandler;
import com.ragagent.framework.task.JobOutboxRepository;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.framework.task.OutboxTaskHandler;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.jobrunr.configuration.JobRunr;
import org.jobrunr.scheduling.JobBuilder;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.jobrunr.server.JobActivator;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** outbox → JobRunr worker → OutboxJobRequestHandler → 域 handler → sent 的端到端契约。 */
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class JobOutboxExecutionIT {

    @Test
    @DisplayName("outbox 行由 JobRunr worker 执行并收口为 sent")
    void workerExecutesOutboxRequest() throws Exception {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource adminDs = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(adminDs);
        JobOutboxWriter writer = new JobOutboxWriter(admin);
        JobOutboxRepository repository = new JobOutboxRepository(admin);

        StubHandler stub = new StubHandler();
        OutboxJobRequestHandler requestHandler =
                new OutboxJobRequestHandler(List.of(stub), repository,
                        org.mockito.Mockito.mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        JobActivator activator = new JobActivator() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T activateJob(Class<T> type) {
                return (T) requestHandler;
            }
        };

        writer.append(910003L, "probe", "{}", null);
        Long outboxId = admin.queryForObject(
                "SELECT id FROM job_outbox WHERE job_type = 'probe' AND status = 'pending'",
                Long.class);
        assertThat(outboxId).isNotNull();

        StorageProvider storage = SqlStorageProviderFactory.using(adminDs);
        try {
            JobRequestScheduler scheduler = JobRunr.configure()
                    .useStorageProvider(storage)
                    .useJobActivator(activator)
                    .useBackgroundJobServerIf(true)
                    .useDashboardIf(false)
                    .initialize()
                    .getJobRequestScheduler();
            scheduler.create(JobBuilder.aJob()
                    .withJobRequest(new OutboxJobRequest(outboxId, 910003L, "probe", "{}", 0)));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            boolean sent = false;
            while (System.nanoTime() < deadline) {
                // 收口（markSent）发生在 handler 返回之后：两个状态都要等，避免竞态误报
                if (stub.executed.get() && "sent".equals(admin.queryForObject(
                        "SELECT status FROM job_outbox WHERE id = ?", String.class, outboxId))) {
                    sent = true;
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(stub.executed.get()).as("worker 执行了 handler").isTrue();
            assertThat(stub.tenantId.get()).isEqualTo(910003L);
            assertThat(sent).as("outbox 收口为 sent").isTrue();
        } finally {
            JobRunr.destroy();
            admin.update("DELETE FROM job_outbox WHERE id = ?", outboxId);
        }
    }

    @Test
    @DisplayName("dedupe_key 只在 pending/dispatched 去重；sent 后可再次入队")
    void dedupeKeyIsScopedToActiveStatuses() {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource adminDs = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(adminDs);
        JobOutboxWriter writer = new JobOutboxWriter(admin);
        String dedupe = "it-dedupe-" + UUID.randomUUID();

        try {
            assertThat(writer.append(910003L, "probe", "{}", dedupe)).isTrue();
            assertThat(writer.append(910003L, "probe", "{}", dedupe)).isFalse();

            admin.update("UPDATE job_outbox SET status = 'sent' WHERE dedupe_key = ?", dedupe);

            assertThat(writer.append(910003L, "probe", "{}", dedupe)).isTrue();
        } finally {
            admin.update("DELETE FROM job_outbox WHERE dedupe_key = ?", dedupe);
        }
    }

    @Test
    @DisplayName("并发 claim 不重叠：两个中继拿到不相交的 id 集合")
    void concurrentClaimsAreDisjoint() throws Exception {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource adminDs = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(adminDs);
        JobOutboxWriter writer = new JobOutboxWriter(admin);
        JobOutboxRepository repository = new JobOutboxRepository(admin);
        long tenant = 910004L;
        int total = 100;

        try {
            for (int i = 0; i < total; i++) {
                writer.append(tenant, "lease-probe", "{}", null);
            }
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<List<JobOutboxRepository.Pending>>> futures = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return repository.claim(60);
                    }));
                }
                start.countDown();

                Set<Long> ids = new HashSet<>();
                int claimed = 0;
                for (Future<List<JobOutboxRepository.Pending>> future : futures) {
                    List<JobOutboxRepository.Pending> rows = future.get(30, TimeUnit.SECONDS);
                    claimed += rows.size();
                    rows.forEach(row -> ids.add(row.id()));
                }
                assertThat(claimed).as("两个中继合计领到全部行").isGreaterThanOrEqualTo(total);
                assertThat(ids).as("同一个 id 不得被两个中继同时领走").hasSize(claimed);
            } finally {
                pool.shutdownNow();
            }
        } finally {
            admin.update("DELETE FROM job_outbox WHERE tenant_id = ?", tenant);
        }
    }

    @Test
    @DisplayName("claim 直接把行推到 dispatched 并写租约")
    void claimWritesDispatchLease() {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource adminDs = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(adminDs);
        JobOutboxWriter writer = new JobOutboxWriter(admin);
        JobOutboxRepository repository = new JobOutboxRepository(admin);
        long tenant = 910005L;

        try {
            writer.append(tenant, "lease-probe", "{}", null);
            Long outboxId = admin.queryForObject(
                    "SELECT id FROM job_outbox WHERE tenant_id = ? AND status = 'pending'",
                    Long.class, tenant);
            assertThat(outboxId).isNotNull();

            List<JobOutboxRepository.Pending> claimed = repository.claim(1);
            assertThat(claimed).extracting(JobOutboxRepository.Pending::id).contains(outboxId);
            assertThat(admin.queryForObject(
                    "SELECT status FROM job_outbox WHERE id = ?", String.class, outboxId))
                    .isEqualTo("dispatched");
            assertThat(admin.queryForObject(
                    "SELECT dispatched_at IS NOT NULL FROM job_outbox WHERE id = ?",
                    Boolean.class, outboxId))
                    .as("领取必须写租约时间，否则回收扫描无法判定超时")
                    .isTrue();
        } finally {
            admin.update("DELETE FROM job_outbox WHERE tenant_id = ?", tenant);
        }
    }

    @Test
    @DisplayName("租约超时退回 pending；重试预算耗尽则直接 dead")
    void expiredLeaseIsReclaimed() {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource adminDs = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(adminDs);
        JobOutboxWriter writer = new JobOutboxWriter(admin);
        JobOutboxRepository repository = new JobOutboxRepository(admin);
        long tenant = 910006L;

        try {
            writer.append(tenant, "lease-probe", "{}", null);
            writer.append(tenant, "lease-probe", "{}", null);
            List<Long> ids = admin.queryForList(
                    "SELECT id FROM job_outbox WHERE tenant_id = ? AND status = 'pending' ORDER BY id",
                    Long.class, tenant);
            assertThat(ids).hasSize(2);
            long retryable = ids.get(0);
            long exhausted = ids.get(1);

            assertThat(repository.claim(2)).hasSize(2);
            admin.update("UPDATE job_outbox SET dispatched_at = now() - interval '20 minutes'"
                    + " WHERE tenant_id = ?", tenant);
            // 第二行模拟重试预算已耗尽（默认 max_retries=3）
            admin.update("UPDATE job_outbox SET attempts = 2 WHERE id = ?", exhausted);

            int reclaimed = repository.reclaimExpired(OffsetDateTime.now().minusMinutes(15));

            assertThat(reclaimed).isEqualTo(2);
            assertThat(admin.queryForObject(
                    "SELECT status FROM job_outbox WHERE id = ?", String.class, retryable))
                    .as("有预算的退回 pending，等下一轮重投")
                    .isEqualTo("pending");
            assertThat(admin.queryForObject(
                    "SELECT dispatched_at FROM job_outbox WHERE id = ?", OffsetDateTime.class, retryable))
                    .as("退回 pending 时清租约，避免下一轮立刻被再回收")
                    .isNull();
            assertThat(admin.queryForObject(
                    "SELECT status FROM job_outbox WHERE id = ?", String.class, exhausted))
                    .as("预算耗尽直接 dead，不再无限重投")
                    .isEqualTo("dead");
        } finally {
            admin.update("DELETE FROM job_outbox WHERE tenant_id = ?", tenant);
        }
    }

    private static final class StubHandler implements OutboxTaskHandler {
        private final AtomicBoolean executed = new AtomicBoolean();
        private final AtomicLong tenantId = new AtomicLong();

        @Override
        public String type() {
            return "probe";
        }

        @Override
        public void handle(long outboxId, long tenantId, String payload, boolean terminal) {
            this.tenantId.set(tenantId);
            executed.set(true);
        }
    }
}
