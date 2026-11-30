-- 必须在仍运行 ParadeDB 旧镜像时通过 psql 执行，不要交给 Flyway。
-- 先删除旧索引及扩展，再用 auto.conf 覆盖旧数据目录中的预加载配置。
BEGIN;
DROP INDEX IF EXISTS public.embeddings_search_idx;
DROP EXTENSION IF EXISTS pg_search;
COMMIT;

-- 上游 ParadeDB 镜像把 pg_search、pg_cron、pg_stat_statements 写入 postgresql.conf。
-- 新镜像保留 PostgreSQL 自带的 pg_stat_statements，但不携带 pg_search、pg_cron。
-- 用 auto.conf 覆盖主配置；RESET 会重新暴露主配置中的 pg_search，空字符串也不能作为空列表。
ALTER SYSTEM SET shared_preload_libraries = 'pg_stat_statements';
