package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.system.service.RuntimeJobViewService;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.DataSourceSyncTaskQueue;
import com.ragagent.datasource.domain.sync.TaskInitiator;
import com.ragagent.datasource.task.JobOutboxDataSourceSyncQueue;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestPayload;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestTask;
import com.ragagent.knowledge.wiki.repository.ingest.JobOutboxWikiIngestQueue;
import com.ragagent.memory.domain.extraction.MemoryExtractPayload;
import com.ragagent.memory.runtime.JobOutboxMemoryExtractQueue;
import java.time.Duration;
import javax.sql.DataSource;
import org.jobrunr.configuration.JobRunr;
import org.jobrunr.jobs.JobId;
import org.jobrunr.scheduling.JobScheduler;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * JobRunr 存储与 V3/V4 schema 的真 PG 契约：表存在、app 角色可 DML、可入队一条 job。
 *
 * <p>Shared-container 由 {@link PostgresTenantIsolationInfra} 启动并跑完整 Flyway（migrations/versioned 全量，当前 V1~V6）；
 * JobRunr 以 {@code ragagent_app} 连接、{@code skip-create=true} 语义（V3 已建表）。</p>
 */
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class JobRunrStorageIT {

    @Test
    @DisplayName("V3/V4 schema 就位，JobRunr 以 app 角色可 enqueue")
    void schemaExistsAndEnqueueWorks() throws Exception {
        var pg = PostgresTenantIsolationInfra.start();
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));

        assertThat(admin.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                   AND table_name LIKE 'jobrunr\\_%'
                """, Integer.class)).as("JobRunr 5 张系统表").isEqualTo(5);
        assertThat(admin.queryForObject("""
                SELECT count(*) FROM information_schema.views
                 WHERE table_schema = 'public' AND table_name = 'jobrunr_jobs_stats'
                """, Integer.class)).as("JobRunr stats 视图").isEqualTo(1);
        assertThat(admin.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_name = 'job_outbox'
                """, Integer.class)).as("V4 outbox 表").isEqualTo(1);

        DataSource app = new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.APP_USER, PostgresTenantIsolationInfra.APP_PASSWORD);
        try (StorageProvider storage = SqlStorageProviderFactory.using(app)) {
            JobScheduler scheduler = JobRunr.configure()
                    .useStorageProvider(storage)
                    .useBackgroundJobServerIf(false)
                    .useDashboardIf(false)
                    .initialize()
                    .getJobScheduler();
            JobId id = scheduler.enqueue(() -> {
                // 只验证存储契约；不启动 worker，不执行。
            });
            assertThat(id).isNotNull();
            assertThat(admin.queryForObject(
                    "SELECT count(*) FROM jobrunr_jobs WHERE id = ?",
                    Integer.class, id.toString())).as("job 已落 jobrunr_jobs").isEqualTo(1);

            RuntimeJobViewService view = new RuntimeJobViewService(objectProvider(storage));
            RuntimeJobViewService.QueueSnapshot snapshot = view.snapshot();
            assertThat(snapshot.available()).isTrue();
            RuntimeJobViewService.QueueRow queue =
                    (RuntimeJobViewService.QueueRow) snapshot.queues().get(0);
            assertThat(queue.pending()).as("入队 job 计入 pending").isGreaterThanOrEqualTo(1);
            RuntimeJobViewService.TaskPage tasks =
                    view.tasks(RuntimeJobViewService.JOBRUNR_QUEUE, "pending", 20, null);
            assertThat(tasks.available()).isTrue();
            assertThat(tasks.tasks()).isNotEmpty();

            admin.update("DELETE FROM jobrunr_jobs WHERE id = ?", id.toString());
        }
    }

    @Test
    @DisplayName("outbox 队列：TaskID 去重与延迟落 not_before")
    void outboxQueuesDedupeAndDelay() throws Exception {
        var pg = PostgresTenantIsolationInfra.start();
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));
        JobOutboxWriter writer = new JobOutboxWriter(admin);

        JobOutboxWikiIngestQueue wiki = new JobOutboxWikiIngestQueue(writer);
        String payload = new ObjectMapper().writeValueAsString(
                new WikiIngestPayload(910003L, "kb-1", "zh"));
        assertThat(wiki.enqueue(new WikiIngestTask(WikiIngestTask.TYPE_WIKI_INGEST, payload,
                Duration.ZERO, 3, Duration.ZERO, "wiki-t-1"))).isTrue();
        assertThat(wiki.enqueue(new WikiIngestTask(WikiIngestTask.TYPE_WIKI_INGEST, payload,
                Duration.ZERO, 3, Duration.ZERO, "wiki-t-1"))).isFalse();

        JobOutboxDataSourceSyncQueue sync = new JobOutboxDataSourceSyncQueue(writer);
        DataSourceSyncPayload syncPayload = new DataSourceSyncPayload(
                TaskInitiator.empty(), "manual", "ds-1", 910003L, "log-1", false, 0);
        assertThat(sync.enqueue(syncPayload, "dssync:ds-1:202612050200", 3,
                Duration.ofMinutes(30))).isEqualTo(DataSourceSyncTaskQueue.Outcome.ENQUEUED);
        assertThat(sync.enqueue(syncPayload, "dssync:ds-1:202612050200", 3,
                Duration.ofMinutes(30))).isEqualTo(DataSourceSyncTaskQueue.Outcome.TASK_ID_CONFLICT);

        JobOutboxMemoryExtractQueue memory = new JobOutboxMemoryExtractQueue(writer);
        memory.enqueue(new MemoryExtractPayload(910003L, "s-1", "sess-1", "m-1", "model", "zh"),
                Duration.ofSeconds(30));
        assertThat(admin.queryForObject("""
                SELECT count(*) FROM job_outbox
                 WHERE job_type = 'memory:extract' AND not_before > now()
                """, Integer.class)).isEqualTo(1);

        assertThat(admin.queryForObject("SELECT count(*) FROM job_outbox", Integer.class)).isEqualTo(3);
        admin.update("DELETE FROM job_outbox");
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<StorageProvider> objectProvider(StorageProvider storage) {
        ObjectProvider<StorageProvider> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(storage);
        return provider;
    }
}
