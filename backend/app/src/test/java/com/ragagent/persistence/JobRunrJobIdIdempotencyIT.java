package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.ragagent.config.OutboxJobRequest;
import com.ragagent.config.OutboxJobRequestHandler;
import com.ragagent.framework.task.JobOutboxRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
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

/**
 * JobRunr 9.0.1 的同 id 语义：重复入队**幂等忽略**，不抛异常、不产生第二行。
 *
 * <p>这是 outbox 中继用确定性 jobId 作第二道防线的前提——租约回收会把"已入队但中继崩溃"
 * 的行重投一次，若原任务仍在跑就会并发重复；同 id 再入队被忽略，重复投递就不会变成第二个
 * job。升级 JobRunr 时本用例是回归哨兵：一旦语义变成抛主键异常，relay 的 catch 会把正常行
 * 误判为失败（markFailed），必须先改 relay 再升级。</p>
 */
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class JobRunrJobIdIdempotencyIT {

    @Test
    @DisplayName("同 id 的 enqueue / create 重复调用被忽略，jobrunr_jobs 仍只有 1 行")
    void duplicateJobIdIsIgnored() {
        var pg = PostgresTenantIsolationInfra.start();
        DataSource ds = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
        JdbcTemplate admin = new JdbcTemplate(ds);

        JobOutboxRepository repository = new JobOutboxRepository(admin);
        OutboxJobRequestHandler requestHandler = new OutboxJobRequestHandler(
                List.of(), repository,
                org.mockito.Mockito.mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        JobActivator activator = new JobActivator() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T activateJob(Class<T> type) {
                return (T) requestHandler;
            }
        };

        StorageProvider storage = SqlStorageProviderFactory.using(ds);
        UUID jobId = UUID.nameUUIDFromBytes("outbox:idempotency".getBytes(StandardCharsets.UTF_8));
        OutboxJobRequest request = new OutboxJobRequest(1L, 910003L, "probe", "{}", 0);

        try {
            JobRequestScheduler scheduler = JobRunr.configure()
                    .useStorageProvider(storage)
                    .useJobActivator(activator)
                    .useBackgroundJobServerIf(false)
                    .useDashboardIf(false)
                    .initialize()
                    .getJobRequestScheduler();

            assertThat(scheduler.enqueue(jobId, request)).isNotNull();
            assertThat(rows(admin, jobId)).isEqualTo(1);

            assertThatCode(() -> scheduler.enqueue(jobId, request)).doesNotThrowAnyException();
            assertThat(rows(admin, jobId)).as("同 id 的第二次 enqueue 不得新增行").isEqualTo(1);

            assertThatCode(() -> scheduler.create(JobBuilder.aJob()
                    .withId(jobId)
                    .withName("probe")
                    .withJobRequest(request))).doesNotThrowAnyException();
            assertThat(rows(admin, jobId)).as("同 id 的 create 也不得新增行").isEqualTo(1);
        } finally {
            JobRunr.destroy();
            admin.update("DELETE FROM jobrunr_jobs WHERE id = ?", jobId.toString());
        }
    }

    private static int rows(JdbcTemplate admin, UUID jobId) {
        Integer n = admin.queryForObject("SELECT count(*) FROM jobrunr_jobs WHERE id = ?",
                Integer.class, jobId.toString());
        return n == null ? -1 : n;
    }
}
