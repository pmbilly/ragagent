-- JobRunr 9.0.1 SQL Storage（PostgreSQL）最终 schema。
--
-- 来源：官方 jobrunr-9.0.1.jar 的 storage/sql/common/migrations v000~v017 + postgres 覆写，
-- 折叠为单份基线。运行时配置 jobrunr.database.skip-create=true：应用角色 ragagent_app
-- 只有 schema USAGE、没有 CREATE，禁止 JobRunr 启动期自建表。
--
-- 系统表：无 tenant_id、不挂 RLS（JobRunr 以裸 JDBC 访问，不经过 TenantLine）；
-- 应用角色需要显式 DML 授权（V1 的 GRANT ... ON ALL TABLES 不覆盖后建表）。

CREATE TABLE public.jobrunr_migrations
(
    id          nchar(36) PRIMARY KEY,
    script      varchar(64) NOT NULL,
    installedOn varchar(29) NOT NULL
);

CREATE TABLE public.jobrunr_jobs
(
    id           nchar(36) PRIMARY KEY,
    version      int          NOT NULL,
    jobAsJson    text         NOT NULL,
    jobSignature VARCHAR(512) NOT NULL,
    state        VARCHAR(36)  NOT NULL,
    createdAt    TIMESTAMP    NOT NULL,
    updatedAt    TIMESTAMP    NOT NULL,
    scheduledAt  TIMESTAMP,
    recurringJobId VARCHAR(128)
);
CREATE INDEX jobrunr_state_idx ON public.jobrunr_jobs (state);
CREATE INDEX jobrunr_job_signature_idx ON public.jobrunr_jobs (jobSignature);
CREATE INDEX jobrunr_job_created_at_idx ON public.jobrunr_jobs (createdAt);
CREATE INDEX jobrunr_job_scheduled_at_idx ON public.jobrunr_jobs (scheduledAt);
CREATE INDEX jobrunr_job_rci_idx ON public.jobrunr_jobs (recurringJobId);
CREATE INDEX jobrunr_jobs_state_updated_idx ON public.jobrunr_jobs (state ASC, updatedAt ASC);

CREATE TABLE public.jobrunr_recurring_jobs
(
    id        NCHAR(128) PRIMARY KEY,
    version   int  NOT NULL,
    jobAsJson text NOT NULL,
    createdAt BIGINT NOT NULL DEFAULT '0'
);
CREATE INDEX jobrunr_recurring_job_created_at_idx ON public.jobrunr_recurring_jobs (createdAt);

CREATE TABLE public.jobrunr_backgroundjobservers
(
    id                     NCHAR(36) PRIMARY KEY,
    workerPoolSize         int           NOT NULL,
    pollIntervalInSeconds  int           NOT NULL,
    firstHeartbeat         TIMESTAMP(6)  NOT NULL,
    lastHeartbeat          TIMESTAMP(6)  NOT NULL,
    running                int           NOT NULL,
    systemTotalMemory      BIGINT        NOT NULL,
    systemFreeMemory       BIGINT        NOT NULL,
    systemCpuLoad          NUMERIC(3, 2) NOT NULL,
    processMaxMemory       BIGINT        NOT NULL,
    processFreeMemory      BIGINT        NOT NULL,
    processAllocatedMemory BIGINT        NOT NULL,
    processCpuLoad         NUMERIC(3, 2) NOT NULL,
    deleteSucceededJobsAfter VARCHAR(32),
    permanentlyDeleteJobsAfter VARCHAR(32),
    name VARCHAR(128)
);
CREATE INDEX jobrunr_bgjobsrvrs_fsthb_idx ON public.jobrunr_backgroundjobservers (firstHeartbeat);
CREATE INDEX jobrunr_bgjobsrvrs_lsthb_idx ON public.jobrunr_backgroundjobservers (lastHeartbeat);

CREATE TABLE public.jobrunr_metadata
(
    id        varchar(156) PRIMARY KEY,
    name      varchar(92) NOT NULL,
    owner     varchar(64) NOT NULL,
    value     text        NOT NULL,
    createdAt TIMESTAMP   NOT NULL,
    updatedAt TIMESTAMP   NOT NULL
);

-- v016 的最终统计视图（v014 的 Postgres 覆写随后被 v016 公共版覆盖）。
CREATE VIEW public.jobrunr_jobs_stats
AS
WITH job_stat_results AS (SELECT state, count(*) AS count
    FROM public.jobrunr_jobs
    GROUP BY state
)
SELECT coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results), 0)                            AS total,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'AWAITING'), 0)   AS awaiting,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'SCHEDULED'), 0)  AS scheduled,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'ENQUEUED'), 0)   AS enqueued,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'PROCESSING'), 0) AS processing,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'PROCESSED'), 0)  AS processed,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'FAILED'), 0)     AS failed,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'SUCCEEDED'), 0)  AS succeeded,
       coalesce((SELECT CAST(CAST(value AS char(10)) AS decimal(10, 0))
                 FROM public.jobrunr_metadata jm
                 WHERE jm.id = 'succeeded-jobs-counter-cluster'),
                0)                                                                                        AS allTimeSucceeded,
       coalesce((SELECT sum(job_stat_results.count) FROM job_stat_results WHERE state = 'DELETED'), 0)    AS deleted,
       (SELECT count(*) FROM public.jobrunr_backgroundjobservers)                                        AS nbrOfBackgroundJobServers,
       (SELECT count(*) FROM public.jobrunr_recurring_jobs)                                              AS nbrOfRecurringJobs;

-- 官方迁移编号已全部视为应用（JobRunr skip-create 下仍可能校验该表）。
INSERT INTO public.jobrunr_migrations (id, script, installedOn) VALUES
('00000000-0000-0000-0000-000000000100', 'v000__create_migrations_table.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000001', 'v001__create_job_table.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000002', 'v002__create_recurring_job_table.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000003', 'v003__create_background_job_server_table.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000004', 'v004__create_job_stats_view.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000005', 'v005__update_job_stats_view.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000006', 'v006__alter_table_jobs_add_recurringjob.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000007', 'v007__alter_table_backgroundjobserver_add_delete_config.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000008', 'v008__alter_table_jobs_increase_jobAsJson_size.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000009', 'v009__change_jobrunr_job_counters_to_jobrunr_metadata.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000010', 'v010__change_job_stats.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000011', 'v011__change_sqlserver_text_to_varchar.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000012', 'v012__change_oracle_alter_jobrunr_metadata_column_size.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000013', 'v013__alter_table_recurring_job_add_createdAt.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000014', 'v014__improve_job_stats.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000015', 'v015__alter_table_backgroundjobserver_add_name.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000016', 'v016__alter_jobs_stats_add_awaiting_jobs.sql', '2026-12-04T00:00:00Z'),
('00000000-0000-0000-0000-000000000017', 'v017__change_job_stats_view_to_sql_security_invoker.sql', '2026-12-04T00:00:00Z');

-- JobRunr 以应用角色读写（系统表无 RLS；显式授权，V1 的全表 GRANT 不覆盖后建表）。
GRANT SELECT, INSERT, UPDATE, DELETE ON
    public.jobrunr_migrations,
    public.jobrunr_jobs,
    public.jobrunr_recurring_jobs,
    public.jobrunr_backgroundjobservers,
    public.jobrunr_metadata
TO ragagent_app;
GRANT SELECT ON public.jobrunr_jobs_stats TO ragagent_app;