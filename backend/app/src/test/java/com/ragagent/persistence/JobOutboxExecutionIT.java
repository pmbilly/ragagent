package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.config.OutboxJobRequest;
import com.ragagent.config.OutboxJobRequestHandler;
import com.ragagent.framework.task.JobOutboxRepository;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.framework.task.OutboxTaskHandler;
import java.util.List;
import java.util.UUID;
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
