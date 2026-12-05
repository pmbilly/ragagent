# Agent 工作约定

本仓是 RagAgent（Java 21 / Spring Boot 3.5 / Vue 3）。所有自动化与 Agent 默认从本文读取构建/测试入口与代码规范。

## 构建与测试

| 场景 | 命令 | 说明 |
|---|---|---|
| 日常迭代 | `bash scripts/dev/fast-check.sh` | 约 4 分钟；`-Pfast` 跳过 `@SpringBootTest` 与 `@Tag("slow")`，含 64 守卫 |
| PR / 发布 / 交付 | `mvn -B clean verify` | 全量 app 测试 + 64 守卫 + javadoc，约 8～9 分钟 |
| 定向测试 | `mvn -B -pl backend/app -Dtest=XxxTest test` | 先确保上游模块已 `install`，否则跨模块夹具解析不到 |
| 前端 | `cd frontend && pnpm run type-check && pnpm test` | 改 OpenAPI/契约时再加 `pnpm run check:api` |
| 真 PG IT | `RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify` | 需要 Docker 与 PG 镜像 |
| 冒烟 | `bash scripts/dev/ci-smoke.sh` | 真实 jar；`/health` 200，API 文档默认 404 |

- **不要用 `mvn test` 替代全量门**；fast 档只用于本地迭代，不能作为交付依据。
- 改代码后需要重启 dev 后端：`bash scripts/dev/java-server-down.sh && bash scripts/dev/java-server-up.sh`。
- 未收到明确指令**不要推送、不要发版**；收尾只到本地 commit。

## 关键文档

- 批次交接与当前状态：`docs/internal/HANDOFF.md`
- 质量门禁与快慢分层：`docs/24-测试体系与质量门禁.md`（§24.9）
- 脚本目录索引：`scripts/README.md`
- 架构与边界：`docs/03-整体架构.md`

## 脚本位置

守卫在 `scripts/checks/`，生成器在 `scripts/generators/`，基线在 `scripts/baselines/`，开发/运维在 `scripts/dev/`，一次性工具在 `scripts/tools/`；统一入口仍是 `scripts/run-guards.sh`。

## 代码规范

结构规则以 `ArchitectureRulesTest`、`BusinessApplicationModulesVerifyTest` 与 `scripts/checks/` 为准；本节只列新增/改动代码必须满足、且会被门禁或评审卡住的条款，存量按守卫基线只许收紧。

### 分层与包

- 业务域固定包：`api`（跨域契约）、`controller`（出参放 `controller/vo`）、`service`、`repository`、`mapper`、`domain`（实体）、`dto`（入参）、`assembler`、`adapter`（仅对接外部系统）。新域必须写 `package-info.java` 的四要素。
- 跨域只经属主域 `api` 及 Named Interface；不得 import 他域的 `controller/service/repository/mapper/domain`。新增域间依赖，同步改 `@ApplicationModule(allowedDependencies)` 与 `BusinessApplicationModulesVerifyTest` 的期望矩阵。
- 控制器只做绑定、`@Valid`、调用 Service；不直连 Mapper，不手工装配 Service。新控制器必须标 `@ApiResult`。
- 不新增 `Ops`、`Support`、`Helper`、`Facade` 后缀；只有对接外部系统的类用 `Adapter`。

### HTTP 与错误

- 请求体只用普通对象（`dto` 下的 `XxxRequest`/`XxxPayload`），禁 `String`、`JsonNode`、`Map<String,Object>`；出参用 `controller/vo` 的 `*RespVo`，禁 `ResponseEntity<?>`；控制器内不手工 `readValue/readTree`。
- 新路由放 `/api/admin/v1`、`/api/v1`、`/api/open/v1` 三组前缀，并在 `config/route/` 登记 RBAC 规则。
- 业务错误统一 `BizException.of(DomainCode, status, args)`；文案只写进 `backend/framework/src/main/resources/i18n/messages*.properties`（7 语种，en-US 为手写源），不硬编码英文。

### 数据访问

- 写库默认 `ServiceImpl` 的 `save/updateById/removeById`；新增手写 SQL 只限 upsert、`FOR UPDATE/SKIP LOCKED`、jsonb、pgvector/PGroonga、聚合，并写进 Mapper XML。
- `LambdaQueryWrapper`/`LambdaUpdateWrapper` 只在 `repository`；禁字符串列名 Wrapper；`JdbcTemplate` 只在白名单包。
- 不新增手写 `tenant_id` 条件（拦截器注入 + RLS 兜底）；软删用显式 `deleted_at IS NULL`，不加 `@TableLogic`；跨线程传租户必须走 `TenantScope`。
- 事务内不调用 LLM、Embedding、向量库、渠道、第三方；提交后动作走 `AFTER_COMMIT` 或 `job_outbox`。
- 一张表一个写属主；跨表 join 只在只读 QueryRepository；跨域不 join。

### 注释与规模

- Java 用 4 空格缩进、中文 Javadoc；魔法值收口为常量或枚举。
- 注释只写当前事实：不写迁移史、批次号、日期戳；整行横线分隔改为 `// ── 段名 ──`。
- 新增代码不得出现 >600 行主源码、>80 行方法、>7 参方法/构造器；嵌套 3 层封顶。触线先拆，不改基线。
- 新增/移动包、端口、管线插件后，跑对应 `python3 scripts/generators/gen-*.py`（默认写盘）再提交。

### 前端

- 请求/响应类型只用 `frontend/packages/api-client` 的 OpenAPI 生成类型；改契约后跑 `pnpm run check:api`。
- 自有 JSON 键统一 camelCase（= 后端字段名），不写 snake；`packages/` 不得反向依赖 `apps/`。
