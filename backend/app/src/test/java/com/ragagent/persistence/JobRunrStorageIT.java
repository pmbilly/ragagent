package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.jobrunr.configuration.JobRunr;
import org.jobrunr.jobs.JobId;
import org.jobrunr.scheduling.JobScheduler;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * JobRunr 存储与 V3/V4 schema 的真 PG 契约：表存在、app 角色可 DML、可入队一条 job。
 *
 * <p>Shared-container 由 {@link PostgresTenantIsolationInfra} 启动并跑完整 Flyway（V1~V4）；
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
            admin.update("DELETE FROM jobrunr_jobs WHERE id = ?", id.toString());
        }
    }
}
