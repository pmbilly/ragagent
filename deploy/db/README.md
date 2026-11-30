# PostgreSQL 17 + pgvector + PGroonga

默认 PostgreSQL 引擎使用 pgvector 做向量召回、PGroonga 做多语言关键词召回，不再依赖 ParadeDB `pg_search`。开发、CI、Testcontainers 和生产使用同一个镜像定义。

## 构建与验证

```bash
# 本机构建（按本机架构）
PLATFORM="$(case "$(uname -m)" in arm64|aarch64) echo linux/arm64 ;; *) echo linux/amd64 ;; esac)" \
  bash deploy/db/build.sh

# 生产/CI 默认构建 linux/amd64
bash deploy/db/build.sh

# 验证扩展、多语种召回、拉丁去重音、全半角归一化、PGroonga 打分和 pgvector 距离排序
bash deploy/db/smoke.sh ragagent/postgres:17-pgvector-pgroonga

# 在独立容器和数据卷验证 v0.11.8 数据原地升级；结束后自动清理
bash deploy/db/upgrade-smoke.sh ragagent/postgres:17-pgvector-pgroonga refs/heads/v0.11.8
```

构建需要访问 PGDG 与 `packages.groonga.org`。`HTTP_PROXY`、`HTTPS_PROXY` 会透传给 Docker 构建。`REPO`、`TAG` 可覆盖镜像坐标；`--push` 在构建后推送。

根目录开发编排会在镜像不存在时自动构建：

```bash
docker compose up -d --build postgres
```

## 从 ParadeDB 原地升级

升级前必须停止应用、备份数据卷，并先在同版本数据副本上验证。旧 ParadeDB 镜像会把 `pg_search` 等库写入数据目录的 `shared_preload_libraries`，不能直接换成新镜像，否则 PostgreSQL 会因找不到 `pg_search` 而无法启动。

1. 保持旧 ParadeDB 容器运行，在旧镜像内执行准备脚本（不要把该脚本交给 Flyway）：

   ```bash
   docker compose exec -T postgres psql -U postgres -d RagAgent -v ON_ERROR_STOP=1 \
     < deploy/db/prepare-paradedb-upgrade.sql
   ```

   脚本删除旧 BM25 索引与 `pg_search`，并用 `postgresql.auto.conf` 将预加载列表改为 PostgreSQL 自带的 `pg_stat_statements`。旧镜像默认携带的 `pg_cron` 不再预加载；若部署另外使用了自定义预加载库或 `pg_cron` 定时任务，须先单独制定兼容方案，不要直接执行该脚本。准备完成后旧应用的关键词检索已不可用，应保持应用停止。

2. 停止旧容器，以同一数据卷启动新镜像：

   ```bash
   docker compose stop postgres
   docker compose up -d --build postgres
   ```

3. 审核 V1 的有意基线变更后，用与应用相同的 Flyway 10.10.0 执行一次 `repair`，再启动应用。旧库的 `flyway_schema_history` 保存着旧 V1 校验和；不修复会在 V13 执行前直接校验失败。以下是本机 dev 的完整命令，生产环境须替换为实际可达的 JDBC 地址和凭据：

   ```bash
   docker run --rm --add-host=host.docker.internal:host-gateway \
     -v "$PWD/migrations/versioned:/flyway/sql" \
     flyway/flyway:10.10.0 \
     -url='jdbc:postgresql://host.docker.internal:15432/RagAgent' \
     -user=postgres -password='postgres123!@#' \
     -locations=filesystem:/flyway/sql repair
   ```

   `repair` 更新迁移元数据，不修改业务表，但会处理历史中所有校验和漂移；若输出包含本次 V1 以外的修复项，必须停止并逐项审核。不要通过长期关闭 `validateOnMigrate` 或手工改写历史表绕过。

4. 启动新版应用，由 Flyway 执行 `V13__pgroonga_multilingual_search.sql`，创建 PGroonga 扩展和 `embeddings_content_pgroonga` 索引。全新库的 V1 已创建相同扩展和索引，V13 可幂等执行且无需 `repair`。旧库升级后应确认 V13 已成功记录、`pgroonga` 存在、`pg_search` 不存在、旧 `embeddings_search_idx` 已删除，并抽样验证各业务语种召回。

## 回退

Flyway 不回滚已执行迁移。需要回退应用时，先恢复升级前备份，再运行旧版本；不要在已执行 V13 的数据目录上直接启动旧应用。
