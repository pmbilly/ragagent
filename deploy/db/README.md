# PostgreSQL 17 + pgvector + PGroonga

默认 PostgreSQL 引擎使用 pgvector 做向量召回、PGroonga 做多语言关键词召回。开发、CI、Testcontainers 和生产使用同一个镜像定义。

## 新 V1 基线（不可原地升级）

`migrations/versioned` 现有 V1~V6 共 6 份：`V1__baseline.sql` 一次建齐 57 张应用表、扩展、索引与 RLS 策略，V2~V6 为当前增量（V6 DROP `auth_tokens`）。全新库按版本顺序灌入后，启动时须把 `SPRING_FLYWAY_BASELINE_VERSION` 设为迁移头版本（当前 `12`），否则 baseline-on-migrate 从 V1 打点会重放 V2，其 varchar 预检对已是 bigint 的列报错；它**不是**旧 V1 的增量升级，历史 V2~V14 旧版本已删除。

- **旧 dev 卷必须重建**：Flyway 校验和与表结构都对不上。用 `bash scripts/dev/db-reset-dev.sh`（会二次确认后 `docker compose down -v`，再起 `postgres`/`redis`）。
- **生产/预发**：本方案执行时系统未上线，不接受在旧卷上直接切换；如已有 pre-prod 数据，先 `pg_dump` 再清库。
- 不要通过关闭 `validateOnMigrate`、手工改 `flyway_schema_history` 或保留旧迁移副本绕过；新 V1 的校验和只对全新库有意义。

## 构建与验证

```bash
# 本机构建（按本机架构）
PLATFORM="$(case "$(uname -m)" in arm64|aarch64) echo linux/arm64 ;; *) echo linux/amd64 ;; esac)" \
  bash deploy/db/build.sh

# 生产/CI 默认构建 linux/amd64
bash deploy/db/build.sh

# 验证扩展、多语种召回、拉丁去重音、全半角归一化、PGroonga 打分和 pgvector 距离排序
bash deploy/db/smoke.sh ragagent/postgres:17-pgvector-pgroonga
```

构建需要访问 PGDG 与 `packages.groonga.org`。`HTTP_PROXY`、`HTTPS_PROXY` 会透传给 Docker 构建。`REPO`、`TAG` 可覆盖镜像坐标；`--push` 在构建后推送。

根目录开发编排会在镜像不存在时自动构建：

```bash
docker compose up -d --build postgres
```

## 结构与守卫

- 新 V1 的源码在 `migrations/schema/*.sql`（按域分文件），由 `scripts/generators/assemble-v1-baseline.py` 拼成 V1；`--check` 逐字节比对。
- RLS 由 `scripts/generators/gen-rls-policies.py` 从 `scripts/baselines/tenant-table-classification.json` 生成 `90_rls.sql`；`--check` 校验漂移。
- 结构契约由 `RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify` 中的 `SchemaBaselineContractTest` 对真实 PostgreSQL catalog 断言（表数、bigint 主键、timestamptz、软删部分唯一索引、57 表 RLS、引用列例外）。

## 回退

Flyway 不回滚已执行迁移。回退 = 恢复旧版本代码/旧镜像，并按旧基线重建数据库；没有“新 V1 → 旧 V1”的原地回退路径。