# 新 V1 基线重建与主键/时间/软删统一实施方案

- 日期：2026-12-02
- 状态：待评审
- 对应蓝图：D22、5.7、5.7.1、7.1、7.3
- 前置依赖：无。建议先于《数据访问层治理实施方案》执行，或与其按域交替执行
- 本方案性质：只规定实施方案；本文件形成时未修改 Java、SQL、应用配置，也未运行项目测试

## 0. 给实施 Agent 的执行约束

1. 这是**未上线前的破坏性基线重建**，不是增量迁移。目标环境必须允许清空数据库；不写 `ALTER TABLE ... TYPE` 兼容脚本，不保留 V2~V14，不做双写/触发器/视图过渡。
2. 先写契约测试，再写 DDL。任何 DDL 批次都必须在干净 PostgreSQL 17 + pgvector + PGroonga 上从零执行成功。
3. 不改产品行为与 HTTP 契约：前端仍收发字符串 ID；SSE、MCP、ES/Milvus、IM 外部协议仍用字符串。只在 Java 域内把对象 ID 改为 `Long`。
4. 不把“主键 bigint”扩大成“所有 `*_id` 都 bigint”。对象引用、公共主体引用、外部协议 ID、多态归属必须逐列分类，并登记到例外清单。
5. 不用 PostgreSQL 超级用户或表属主证明 RLS。隔离断言一律走 `ragagent_app` / `ragagent_tool`（`NOSUPERUSER NOBYPASSRLS`）。
6. 禁止通配 `sed` 批量改 ID 类型。按域改实体/仓储/服务，让编译器列出调用点；每个域单独提交。
7. `main` 冻结期间执行；每批开始前 `git status` 必须干净。改动 V1 后必须同步 `TestSchema` 与 `scripts/checks/check-schema-parity.py`，未同步不得合并。
8. 本方案与 `tenant-plugin-rls-remediation-2026-11-26.md` 的“不改写 V1”约束不同：那条约束适用于已发布迁移期；本次经确认是未上线前的基线重建，允许重写 V1，但必须先完成第 4 节 Task 0~Task 1 的安全网。

## 1. 目标与非目标

### 1.1 目标

1. **单一 V1**：57 张表、扩展、索引、RLS 角色/函数/策略一次建齐；全新库只执行 V1 即可启动。
2. **主键统一**：51 张代理键表统一 `bigint` 雪花 ID（MyBatis-Plus `ASSIGN_ID`），去掉 `varchar(36)` UUID、`integer` 自增与 `models/skills` 的字符串主键；6 张纯关联表保留复合主键。
3. **租户列统一**：48 个 `tenant_id` 全部为 `bigint`；57 张表的 RLS 策略随 V1 建立；`tenant_id IS NULL` 的平台内置语义只保留在已登记的表。
4. **时间统一**：所有时间列 `timestamptz`；Java 域内统一 `OffsetDateTime`。
5. **软删统一**：28 张业务实体表统一 `deleted_at timestamptz`；唯一索引改为 `WHERE deleted_at IS NULL` 的部分索引；查询由 Repository 统一过滤，`SoftDeleteFilterGuard` 兜底。
6. **ID 边界统一**：Entity / Repository / Domain / `api` 端口用 `Long`；HTTP、JSON、SSE、引擎 SPI、外部协议用字符串。HTTP 边界由 `IdCodec` 解析/格式化，不做全局 `Long -> String` Jackson 序列化。
7. **可验证**：新增 `SchemaBaselineContractTest`，对真实 PostgreSQL 的 `information_schema` / `pg_indexes` / `pg_class` / `pg_policies` 做结构性断言。

### 1.2 非目标

- 不做线上数据迁移、双写、兼容视图、灰度切换。
- 不改产品行为、不改前端组件、不改 API 路径或字段名。
- 不引入 `@TableLogic`（决策见 2.4）。
- 不把 Elasticsearch / Milvus / 对象存储 / Redis 的内部 ID 改成 bigint。
- 不顺带升级 Spring Boot、Modulith、MapStruct、Redisson、JobRunr、Sa-Token。
- 不重写全部 616 个测试类；但必须让现有测试通过，必要时新增/调整夹具。
- 不在本方案内完成数据访问层治理（注解 SQL 迁 XML、JdbcTemplate 收敛）；两项按域交替执行，见第 8 节。

## 2. 已核实基线与关键判断

### 2.1 表与列盘点

对当前 `migrations/versioned/V1__baseline.sql`、`V2`~`V14` 与 `scripts/baselines/tenant-table-classification.json` 的只读盘点：

| 项目 | 当前值 | 说明 |
|---|---:|---|
| 物理表 | 57 | 含 `V4` 的 `passports/customers` 与 V1 末尾折叠的 `skills` |
| 代理键主表 | 51 | 38 张 `varchar(36)` UUID + 2 张 `integer`（`tenants`、`embeddings`）+ 9 张 `bigint` + `models`/`skills` 的 `varchar(64)` |
| 复合键/无代理键表 | 6 | `knowledge_tag_relations`、`mcp_metadata`、`memory_extraction_sessions`、`memory_item_embeddings`、`user_kb_pins`、`user_resource_favorites` |
| 含 `tenant_id` 的表 | 48 | 24 张 `integer`、24 张 `bigint`；3 张允许 NULL：`users`、`tenant_api_keys`、`skills` |
| 无 `tenant_id` 的表 | 9 | `auth_tokens`、`embeddings`（V11 前）、`passports`、`system_settings`、`tenants` 等；以分类 JSON 为准 |
| 软删表（含 `deleted_at`） | 28 | V1 常规段 27 张 + 末尾折叠的 `skills` |
| 时间列 | 132 处 `timestamptz`，38 处 `timestamp without time zone` | 后者分布在 12 张表：`data_sources`、`mcp_oauth_clients`、`mcp_oauth_tokens`、`mcp_services`、`mcp_tool_approvals`、`resource_bindings`、`resources`、`storage_backends`、`sync_logs`、`temporary_documents`、`vector_stores`、`web_search_providers` |
| 唯一索引 | 32 条 | V1+V4 31 条 + `skills` 1 条；其中 15 条没有 `deleted_at IS NULL` 谓词，需逐条复核 |
| 外键 | 14 条 | 多数跨表引用仍是逻辑引用，无 FK |
| `*_id` 引用列 | 119 个 | 其中 72 个是 `varchar(36)` 形态的对象引用；其余是外部 ID、多态 ID、显示序列 |
| `@TableId` | 55 处 | 10 处 `AUTO`、38 处 `INPUT`、其余默认；**没有 `ASSIGN_ID`** |
| 测试规模 | 616 个测试类 | `TestSchema` 为 1008 行 H2 手写 DDL |

**`models.id` 的特殊性**：它当前是 `varchar(64)`，同时被 `deploy/builtin_models.yaml.example` 当作“稳定配置键”（必填、≤64、按 id 幂等 upsert）。直接换成雪花 bigint 会让运维无法手写稳定键。目标 schema 增加 `models.code varchar(64) NOT NULL` 作为稳定自然键，`models.id` 改为 bigint 代理键；`builtin_models.yaml` 的 `id` 字段改名为 `code`，`BuiltinModelsReconciler` 按 `(tenant_id, code)` 对账。`knowledge_bases.embedding_model_id/summary_model_id` 等对象引用仍指向 bigint `id`。
| Java ID 文本 | 约 2,806 处 `String id*` 形态，267 处 `Long id*` | 含 DTO、控制入参、局部变量与外部 ID；不能当“必须全改”的删除目标 |

### 2.2 为什么现在做

1. 系统未上线，没有历史数据与外部消费者，是唯一可以无损重建基线的窗口。
2. 现有 ID 混用已经影响到类型可读性：`varchar(36)` UUID、`integer` 自增、`bigint` 时间线 ID、`varchar(64)` 模型/技能 ID 并存；每迁一个域都要重新判断一次。
3. `V1__baseline.sql` 是 2026-09-29 的 `pg_dump` 产物，后续 V2~V14 叠加了客户、embed 登录、RLS、PGroonga、配额删除等变更。继续在旧 V1 上追加会让新读者无法判断“最终 schema 到底是什么”。
4. 数据访问治理（注解 SQL 迁 XML）会大量重写 Mapper；如果 ID 类型之后再改，所有 XML 的 `parameterType`、`resultMap`、测试夹具都要二次返工。

### 2.3 关键设计决策

| 编号 | 设计点 | 选定 | 否决项与理由 |
|---|---|---|---|
| S1 | 主键类型 | 代理键统一 `bigint`，应用侧 `ASSIGN_ID` 生成 | 保留 `varchar(36)` UUID：与蓝图 D22 冲突，前端/DB 索引体积更大；保留 `integer` 自增：租户/审计等表跨库合并会冲突 |
| S2 | Java ID 类型 | Entity/Repository/Domain/`api` 用 `Long`；HTTP/JSON/SSE/引擎/外部协议用 `String` | 全链路 `Long`：前端 JS 精度、OpenAPI 类型、外部协议都要改；全链路 `String` + TypeHandler：`@TableId` 不支持 `typeHandler`，`@TableField` 在主键上被 MyBatis-Plus 忽略，无法可靠绑定 `bigint` |
| S3 | 时间类型 | 全部 `timestamptz`，Java `OffsetDateTime` | 保留 `timestamp without time zone`：跨时区租户会算错相对时间 |
| S4 | 软删机制 | 统一 `deleted_at` + 部分唯一索引 + Repository 显式过滤 + `SoftDeleteFilterGuard` | 全局 `@TableLogic`：自定义 XML 不生效、系统通道需要读已删行、部分唯一索引与平台内置行语义冲突（详见 2.4） |
| S5 | RLS 归属 | 策略并入 V1；角色/函数/策略由生成器从分类 JSON 产出 | 独立 V12：新库要跑两份脚本，且“V1 之后才安全”的窗口没有意义；手写 57 段策略：漏一张不会报错 |
| S6 | Schema 源 | `migrations/schema/*.sql` 分域源文件 + `scripts/generators/assemble-v1-baseline.py` 生成 V1 | 直接手改 114KB V1：57 张表跨 17 个域，review 无法按域拆；继续 pg_dump：可读性不达蓝图要求 |
| S7 | 数据迁移 | 不做；目标库清空重建 | 写 ALTER 兼容：系统未上线，成本与风险都不值 |
| S8 | 例外处理 | `scripts/baselines/schema-exceptions.json` 显式登记复合键表、公共引用列、序列列、软删表 | 隐式约定：下一位实施者无法区分“漏改”与“有意保留” |

### 2.4 软删决策：为什么不用 `@TableLogic`

当前代码多处明确选择“显式 `deleted_at IS NULL`，不用 `@TableLogic`”，例如 `SessionRepository`、`Message`、`DataSource`、`Passport`、`Customer` 的类注释。理由不是习惯，而是语义：

1. **自定义 XML 不套逻辑删除**。MyBatis-Plus 的 `@TableLogic` 只作用于 `BaseMapper` 生成的 SQL；迁到 XML 的自定义查询仍要手写 `deleted_at IS NULL`。一半自动、一半手写，读者更难判断。
2. **系统通道需要读已删行**。客户注销、审计追溯、回收站、维护任务需要跨租户/含已删行读取；`@TableLogic` 会把它们静默隐藏，必须逐处找绕过方式。
3. **平台内置行与部分唯一索引**。`skills`、`models`、`mcp_services`、`custom_agents` 的 `tenant_id IS NULL` 是平台内置语义，不是“已删除”。逻辑删除的 `IS NULL` 条件与业务 `tenant_id IS NULL` 容易混淆。
4. **部分唯一索引才是唯一性正确性的来源**。`uq_skills_scope_slug_active`、`uq_...` 已经是 `WHERE deleted_at IS NULL`；`@TableLogic` 不会帮你建索引，也不会防止已删行与未删行冲突。

因此本方案把“统一软删”定义为：**统一列、统一类型、统一部分唯一索引、统一 Repository 过滤、统一守卫**，不引入 `@TableLogic`。这是对蓝图 5.11 第 4 条的显式偏离，登记在本节，评审时确认。

**2026-12-03 评审结论**：D2 已批准，本节即正式 ADR；蓝图 5.11 第 4 条已回写偏离说明。D1 同时批准为“按域渐进迁 PG”：只把被数据访问治理迁移 SQL 覆盖的 H2 Mapper/Repository 用例改 Testcontainers PostgreSQL，其余域继续使用 `TestSchema`；`check-schema-parity.py` 仍保留。因此 Task 14 的“改 TestSchema 与全量测试适配”按非迁移域执行，不再以“去 H2”为目标。D3（受控 SQL 工具生产 fail-closed）属数据访问治理 Task 11，不在本方案重复。

### 2.5 ID 类型决策：为什么 Java 域内必须是 `Long`

`@TableId` 在 MyBatis-Plus 3.5.17 中只有 `value` / `type` 两个属性，没有 `typeHandler`；`TableInfoHelper.initTableIdWithAnnotation` 明确警告：主键字段上的 `@TableField` 不生效。因此：

- 不能给 `String id` 加一个“String <-> bigint”的列级 TypeHandler；
- 也不能靠全局 String TypeHandler，否则所有字符串列都会被误处理；
- 若 `String` 直接绑定 `bigint`，PostgreSQL 预处理语句会报 `column is of type bigint but expression is of type character varying`。

结论：Entity / Repository / Domain / `api` 端口必须用 `Long`。HTTP 边界继续用 `String`，由 `IdCodec` 解析与格式化；这样 OpenAPI 仍是字符串，前端精度不受影响。

## 3. 目标结构

### 3.1 Schema 源文件布局

```
migrations/
├── schema/                         # V1 的唯一可读源；按域分段
│   ├── 00_extensions.sql           # vector / pgroonga / pg_trgm（不再需要 uuid-ossp）
│   ├── 10_foundation.sql           # tenants/users/auth/members/invitations/api-keys/system_settings/audit/passports/customers
│   ├── 20_knowledge.sql            # KB/knowledge/chunk/revision/embedding/tag/span/resource/wiki/temporary_documents
│   ├── 30_session_agent_channel.sql# sessions/messages/suggestions/custom_agents/skills/embed/im
│   ├── 40_mcp_datasource_storage.sql# mcp_*/data_sources/sync_logs/storage_backends
│   ├── 50_memory_favorite_task.sql # memory_*/user_kb_pins/user_resource_favorites/task_*
│   ├── 60_model_vectorstore_websearch.sql # models/vector_stores/web_search_providers
│   └── 90_rls.sql                  # 由 gen-rls-policies.py 生成；角色/函数/57 表策略/授权
└── versioned/
    └── V1__baseline.sql            # 由 assemble-v1-baseline.py 生成，不手改
```

- `assemble-v1-baseline.py` 按文件名排序拼接，写入标准头和分段注释；`--check` 模式逐字节比对，CI 使用。
- `gen-rls-policies.py` 读 `scripts/baselines/tenant-table-classification.json`，生成 A/B/C/D 四类策略；`--check` 模式比对。
- V2~V14 全部删除；`build/generated-migrations` 由 Maven `prune-generated-migrations` 清理后只保留 V1。
- `migrations/schema` 在 V1 冻结后保留为“V1 源”，后续变更走 V2+，不再修改 V1 源。若未来需要重建 V1，重新运行生成器。

### 3.2 类型与命名规范

| 对象 | 规范 |
|---|---|
| 代理键 | `id bigint NOT NULL`，无 DEFAULT；`@TableId(type = IdType.ASSIGN_ID)`；`Long` |
| 复合键 | 保留原列；在 `schema-exceptions.json` 登记；实体用 `@TableId` 不适用时用 `@TableName` + 复合条件 |
| 租户列 | `tenant_id bigint`；普通表 `NOT NULL`；`users`/`tenant_api_keys`/`skills` 允许 NULL；`tenants` 用 `id` 作租户键 |
| 时间 | `created_at/updated_at/deleted_at timestamptz`；业务时间列全部 `timestamptz`；默认 `now()`；Java `OffsetDateTime` |
| 软删 | `deleted_at timestamptz NULL`；28 张业务实体表；纯关联/事件/审计表不软删 |
| 唯一索引 | `uq_<table>_<columns>`；软删表必须 `WHERE deleted_at IS NULL`；序列列 `seq_id` 也使用部分唯一 |
| 外键 | 只加聚合内强归属；跨域引用不建 FK，靠 `api` 校验；`fk_<table>_<column>` |
| 索引 | `idx_<table>_<columns>`；租户表首列 `tenant_id`；软删表带 `WHERE deleted_at IS NULL` |
| 约束 | `pk_/fk_/uq_/ck_` 显式命名，不用 pg_dump 自动名 |
| 字符串 | 外部/公共引用用 `varchar(n)`；不要再用 `varchar(36)` 存 UUID 主键 |

### 3.3 ID 边界规则

| 层 | ID 类型 | 说明 |
|---|---|---|
| HTTP path/query | `String` | `@PathVariable String id` / `@RequestParam String id`；进入 Controller 后 `IdCodec.required` 转 `Long` |
| HTTP JSON 请求 | `String` | 保持 OpenAPI 字符串类型；Service 解析 |
| HTTP JSON 响应 / VO | `String` | Assembler 用 `IdCodec.format`；不把 `Long` 直接序列化 |
| Controller -> Service | `Long` | 领域 ID；外部公共 ID（agentId/userId/visitorId）保持 `String` |
| Service -> Repository | `Long` | 对象 ID；Condition 对象内也用 `Long` |
| Repository / Entity | `Long` | `@TableId(type = ASSIGN_ID)`；主键无 DB 默认 |
| `api` 端口（跨域） | `Long` | 对象 ID；外部 ID 保持 `String` 并命名 `*Key/*Ref` |
| 引擎 API / SSE / MCP / ES / Milvus | `String` | 数字字符串；由 app 边界 `IdCodec.format` 生成 |
| JSON 配置（`custom_agents.config` 等） | `String` | 数字字符串，禁止写 number（前端精度） |

### 3.4 必须保留字符串的列（例外清单）

以下列不是“漏改”，是**公共/外部/多态引用**，写入 `scripts/baselines/schema-exceptions.json` 并在契约测试中校验：

1. **内建 Agent 引用**：`embed_channels.agent_id`、`im_channels.agent_id`、`im_channel_sessions.agent_id`、`sessions.agent_id`、`messages.agent_id`。值可以是 `builtin-quick-answer` 等 YAML 内建键，或自定义 Agent 的数字字符串。
2. **公共主体引用**：`sessions.user_id`、`messages.user_id`（若存在）、`user_kb_pins.user_id`、`user_resource_favorites.user_id`。值可能是 `web_user:` / `im_user:` / `embed_visitor:` 等主体键，不是单一 `users.id`。
3. **多态归属/审计目标**：`resource_bindings.owner_id`、`resource_access_grants.grantee_id`、`audit_logs.target_id`、`audit_logs.scope_id`。目标类型不唯一。
4. **外部协议 ID**：`mcp_oauth_clients.client_id`、`mcp_oauth_tokens.user_id/principal_id`、`memory_*.subject_id`、`embeddings.source_id`、`knowledge_processing_spans.span_id/parent_span_id`、`im_channel_sessions.user_id/chat_id/thread_id`。
5. **显示序列**：`chunks.seq_id`、`knowledge_tags.seq_id` 保持 `bigint` + sequence；不是主键，契约测试允许这两个 sequence 存在。

**必须转换的引用列**（示例，完整清单在 Task 0 生成）：`auth_tokens.user_id`、`tenant_members.user_id`、`tenant_invitations.invitee_user_id/invited_by`、`audit_logs.actor_user_id/target_user_id`、`knowledge_bases.embedding_model_id/summary_model_id/vector_store_id/storage_backend_id/creator_id`、`knowledges.embedding_model_id`、`chunks.knowledge_base_id/knowledge_id/pre_chunk_id/next_chunk_id/parent_chunk_id/tag_id`、`sessions.knowledge_base_id/rerank_model_id/summary_model_id`、`messages.session_id/model_id`、`mcp_*` 的 `service_id`、`memory_*` 的 `knowledge_id/knowledge_base_id/session_id/source_session_id/source_message_id`、`wiki_*` 的 `page_id/folder_id` 等。

### 3.5 `IdCodec` 契约

新增 `com.ragagent.framework.persistence.IdCodec`：

```java
public static long required(String raw, String field);
public static Long optional(String raw, String field);
public static String format(Long id);   // null -> ""
public static String format(long id);
```

- `required`：`null`/空串/非数字/溢出/`<=0` -> `BizException.of(FrameworkCode.INVALID_ID, 400, field)`。
- `optional`：空串/`null` -> `null`；其余同 `required`。
- `format`：`null` -> 空串，保持现有 JSON 可选 ID 的空串语义。
- 新增 `FrameworkCode.INVALID_ID(1001001031)`，7 个语种的 `code_1001001031` 文案同步。
- 不做全局 `Long -> String` Jackson 模块，避免把计数、大小、配额等 Long 字段也变成字符串。

## 4. 任务分解

> 每个任务都以“先写失败测试 -> 最小实现 -> 验证 -> 提交”执行。DDL 任务中的 `SchemaFragmentIT` 只验证本片段；全量契约测试在 Task 6 首次转绿，Task 14 收尾。

### Task 0：冻结基线、生成例外清单、写失败契约测试

**Files**

- Create：`scripts/baselines/schema-exceptions.json`
- Create：`backend/app/src/test/java/com/ragagent/persistence/SchemaBaselineContractTest.java`
- Create：`backend/app/src/test/java/com/ragagent/persistence/SchemaFragmentIT.java`
- Modify：`backend/app/src/testFixtures/java/com/ragagent/TestSchema.java`（本任务只加测试辅助方法，不改类型）

**Interfaces**

- `SchemaBaselineContractTest` 读取 `SourceRoots.repoRoot()/scripts/baselines/schema-exceptions.json`，通过 `PostgresTenantIsolationInfra.start()` 拿到已迁移的真实 PG。
- 断言：57 张表；非复合键表 `id` 为 `bigint` 且无 default；所有 `tenant_id` 为 `bigint`；`models.code varchar(64)` 存在且 `(tenant_id, code)` 部分唯一；不存在 `timestamp without time zone`；28 张软删表有 `deleted_at timestamptz`；软删表唯一索引含 `deleted_at IS NULL`；57 张表 `relrowsecurity` + `relforcerowsecurity` 为真；策略名与 A/B/C/D 分类匹配。
- 例外清单结构：`compositeKeyTables`（6）、`softDeleteTables`（28）、`sequenceColumns`（2）、`publicReferenceColumns`（表+列+原因）。

**Steps**

- [ ] 写 `SchemaBaselineContractTest`，在当前 V1 上运行，预期失败并打印差异计数（应为 51 张 ID 不符、38 处 timestamp、RLS 0 等）。
- [ ] 生成 `schema-exceptions.json`：从当前 DDL 抽出 6 张复合键表、28 张软删表、2 个序列列、所有保留字符串的引用列；每列写原因。
- [ ] 写 `SchemaFragmentIT`：在共享容器里重建 `public` schema，执行指定 fragment，查询 `information_schema` 断言表/列类型。
- [ ] `mvn -B -pl backend/app -am test-compile` 通过；提交 `test(schema): 新 V1 结构契约与例外清单`。

### Task 1：Schema 组装器 + RLS 生成器

**Files**

- Create：`scripts/generators/assemble-v1-baseline.py`
- Create：`scripts/generators/gen-rls-policies.py`
- Create：`scripts/tests/test_assemble_v1_baseline.py`
- Create：`scripts/tests/test_gen_rls_policies.py`
- Create：`migrations/schema/00_extensions.sql`
- Create：`migrations/schema/90_rls.sql`（由生成器产出，先提交生成结果）

**Interfaces**

- `assemble-v1-baseline.py [--check]`：按文件名排序读取 `migrations/schema/*.sql`，写 `migrations/versioned/V1__baseline.sql`；文件头固定为“由脚本生成，不要手改”。
- `gen-rls-policies.py [--check]`：读 `scripts/baselines/tenant-table-classification.json`，生成角色、`ragagent_system_scope()`/`ragagent_tenant_id()`、57 表 `ENABLE/FORCE ROW LEVEL SECURITY`、A/B/C/D 策略、`ragagent_app`/`ragagent_tool` 授权。以当前 `V12` 为语义参考，不改变策略名。
- `00_extensions.sql`：`vector`、`pgroonga`、`pg_trgm`；去掉 `uuid-ossp`（新库不再需要）。

**Steps**

- [ ] 写两个 Python 测试：空目录/乱序文件/`--check` 漂移；分类 JSON 少一张表时生成器缺策略。
- [ ] 实现两个脚本，先让测试红 -> 绿。
- [ ] 用生成器产出 `90_rls.sql`，与当前 V12 逐条对比（策略名、角色、函数、授权）。
- [ ] `python3 scripts/tests/test_assemble_v1_baseline.py`、`python3 scripts/tests/test_gen_rls_policies.py` 通过。
- [ ] 提交 `feat(schema): V1 组装器与 RLS 策略生成器`。

### Task 2：基础域 DDL（10_foundation.sql）

**Files**

- Create：`migrations/schema/10_foundation.sql`
- Modify：`migrations/schema/90_rls.sql`（重新生成）

**Tables**：`tenants`、`users`、`auth_tokens`、`tenant_members`、`tenant_invitations`、`tenant_api_keys`、`system_settings`、`audit_logs`、`passports`、`customers`。

**要点**

- `tenants.id` -> `bigint`；去掉 `integer` identity/sequence；`default_storage_backend_id` -> `bigint NULL`。
- `users.id` -> `bigint`；`tenant_id` 保留 `bigint NULL`（home 工作空间，不参与 RLS）。
- `auth_tokens.id` -> `bigint`；`user_id` -> `bigint`；`token`/`token_type` 不变。
- `tenant_members.user_id`、`tenant_invitations.invitee_user_id/invited_by` -> `bigint NULL`；`tenant_api_keys.tenant_id` 保留 `NULL`（平台 Key）、`created_by` -> `bigint NULL`。
- `audit_logs.actor_user_id/target_user_id` -> `bigint NULL`（系统动作写 NULL）；`target_id/scope_id` 保留 `varchar`（多态）；删除 `audit_logs_id_seq`。
- `system_settings.id` -> `bigint`，无 default。
- `passports.id`、`customers.id`、`customers.passport_id` -> `bigint`；`identifier`/`credential_hash` 保持字符串。
- 全部时间列 `timestamptz`；`deleted_at` 只保留在 `tenants/users/tenant_members/tenant_invitations/customers/passports` 等业务实体上；`auth_tokens/system_settings/audit_logs` 不软删。
- `created_by/updated_by/created_user_id` 等用户引用 -> `bigint NULL`（系统动作写 NULL）。
- 唯一索引：`users` email/username、`customers (tenant_id, passport_id)`、`passports (kind, identifier)` 全部部分索引 `WHERE deleted_at IS NULL`。

**Steps**

- [ ] 写 `SchemaFragmentIT` 片段断言：10 张表存在；`tenants.id`/`users.id`/`auth_tokens.id` 为 bigint；`tenant_id` 为 bigint；无 `timestamp without time zone`；无 `uuid_generate_v4`/`nextval` 主键默认。
- [ ] 写 DDL，运行片段测试，预期先红后绿。
- [ ] 重新生成 `90_rls.sql`，确认 10 张表的类策略存在。
- [ ] 提交 `feat(schema): 基础域 V1 DDL 与主键统一`。

### Task 3：知识域 DDL（20_knowledge.sql）

**Tables**：`knowledge_bases`、`knowledges`、`chunks`、`chunk_revisions`、`embeddings`、`knowledge_tags`、`knowledge_tag_relations`、`knowledge_processing_spans`、`resources`、`resource_bindings`、`resource_access_grants`、`temporary_documents`、`wiki_pages`、`wiki_page_revisions`、`wiki_folders`、`wiki_page_issues`。

**要点**

- 所有代理键 -> `bigint`；`embeddings.id` 从 `integer` -> `bigint`；`chunks.seq_id`/`knowledge_tags.seq_id` 保留 bigint sequence（显示序列）。
- `knowledge_bases.embedding_model_id/summary_model_id/vector_store_id/storage_backend_id/creator_id` -> `bigint`（可空列保留 `NULL`）；`knowledges.embedding_model_id` 同。
- `chunks.knowledge_base_id/knowledge_id/pre_chunk_id/next_chunk_id/parent_chunk_id/tag_id`、`chunk_revisions.*`、`knowledge_tag_relations.*`、`knowledge_processing_spans.knowledge_id`、`embeddings.chunk_id/knowledge_id/knowledge_base_id`、`resources/resource_bindings.resource_id`、`resource_access_grants.resource_id`、`wiki_*` 的对象引用 -> `bigint`。
- `chunk_revisions.editor_id`、`chunks.last_editor_id/editor_id`、`wiki_*` 的 `created_by/updated_by/editor_id` 等用户引用 -> `bigint NULL`（系统动作写 NULL）。
- `resource_bindings.owner_id`、`resource_access_grants.grantee_id`、`embeddings.source_id`、`knowledge_processing_spans.span_id/parent_span_id` 保留字符串（例外清单）。
- 所有 jsonb 列保持 `jsonb`，Java TypeHandler 不变；所有时间列 `timestamptz`。
- `chunks`/`knowledge_tags` 的 `seq_id` 唯一索引改为部分索引；`knowledge_tags (tenant_id, knowledge_base_id, name)` 改为 `WHERE deleted_at IS NULL`。
- 保留 PGroonga 索引 `embeddings_content_pgroonga`（从 V13 折叠进来）。

**Steps**

- [ ] 片段测试：16 张表、`knowledge_bases.id` bigint、`embeddings.id` bigint、`tenant_id` bigint、无 timestamp without TZ、软删表部分唯一索引。
- [ ] 写 DDL + PGroonga 索引；运行测试。
- [ ] 重新生成 RLS；确认 `resource_access_grants`/`knowledge_processing_spans`/`messages` 等 V11 补列现在直接 `NOT NULL bigint`。
- [ ] 提交 `feat(schema): 知识域 V1 DDL 与 bigint 主键`。

### Task 4：会话/Agent/渠道/MCP/数据源/存储 DDL（30/40）

**Files**

- Create：`migrations/schema/30_session_agent_channel.sql`
- Create：`migrations/schema/40_mcp_datasource_storage.sql`

**Tables**

- 30：`sessions`、`messages`、`message_suggestion_sets`、`message_suggestion_events`、`custom_agents`、`skills`、`embed_channels`、`im_channels`、`im_channel_sessions`。
- 40：`mcp_services`、`mcp_metadata`、`mcp_oauth_clients`、`mcp_oauth_tokens`、`mcp_tool_approvals`、`data_sources`、`sync_logs`、`storage_backends`。

**要点**

- `sessions.id`、`messages.id`、`message_suggestion_sets.id` -> `bigint`；`message_suggestion_events.id` 保持 bigint 但改为 `ASSIGN_ID`。
- `sessions.knowledge_base_id/rerank_model_id/summary_model_id`、`messages.session_id/model_id` -> `bigint`；`sessions.user_id`、`messages.user_id`、`agent_id`、`embed/im*.agent_id`、`im_channel_sessions.user_id/chat_id/thread_id` 保留字符串（公共引用）。
- `custom_agents.id`、`skills.id` -> `bigint`；`skills.slug` 保留唯一自然键；`models` 在 Task 5 处理。
- `mcp_services.id`、`mcp_oauth_clients.id`、`mcp_oauth_tokens.id`、`mcp_tool_approvals.id`、`data_sources.id`、`sync_logs.id`、`storage_backends.id` -> `bigint`；`mcp_metadata` 复合键保留；`mcp_oauth_clients.client_id`、`mcp_oauth_tokens.user_id/principal_id` 保留字符串。
- `created_by/updated_by` 等用户引用（`custom_agents/skills/mcp_services/data_sources/storage_backends`）-> `bigint NULL`；系统动作写 NULL。
- 所有时间列 `timestamptz`（30/40 覆盖 10 张 `timestamp without time zone` 表；`vector_stores`/`web_search_providers` 在 Task 5）。
- `skills` 的 `uq_skills_scope_slug_active` 保留部分索引；`im_channel_sessions` 的唯一索引保留 `deleted_at IS NULL`。

**Steps**

- [ ] 片段测试：17 张表；所有代理键 bigint；`sessions.user_id`/`*.agent_id`/`mcp_oauth_tokens.principal_id` 仍为 varchar；无 timestamp without TZ。
- [ ] 写两份 DDL + 索引；运行测试。
- [ ] 重新生成 RLS；确认 B 类 `skills/custom_agents/mcp_services` 与 A 类表策略齐全。
- [ ] 提交 `feat(schema): 会话/渠道/MCP/数据源 V1 DDL`。

### Task 5：内存/收藏/任务/模型/向量库/网页搜索 DDL（50/60）

**Files**

- Create：`migrations/schema/50_memory_favorite_task.sql`
- Create：`migrations/schema/60_model_vectorstore_websearch.sql`

**Tables**

- 50：`memory_subjects`、`memory_items`、`memory_item_embeddings`、`memory_doc_affinity`、`memory_tombstones`、`memory_topic_stats`、`memory_extraction_sessions`、`user_kb_pins`、`user_resource_favorites`、`task_pending_ops`、`task_dead_letters`。
- 60：`models`、`vector_stores`、`web_search_providers`。

**要点**

- memory 代理键 -> `bigint`；`subject_id` 保留 `varchar(512)`；`knowledge_id/knowledge_base_id/session_id/source_session_id/source_message_id` -> `bigint`；`memory_extraction_sessions` 复合键保留。
- `user_kb_pins.user_id`、`user_resource_favorites.user_id` 保留字符串（公共主体引用）；`knowledge_base_id/resource_id` -> `bigint`。
- `task_pending_ops.id`、`task_dead_letters.id` -> `bigint`（当前已是，确认 ASSIGN_ID 无 sequence）。
- `models.id` 从 `varchar(64)` -> `bigint`，新增 `models.code varchar(64) NOT NULL`；`models.tenant_id` 保持 `NOT NULL`（平台内置用 `is_builtin`，不是 NULL）；唯一键 `(tenant_id, code)` 用部分索引 `WHERE deleted_at IS NULL`；`vector_stores.id`、`web_search_providers.id` -> `bigint`；`vector_stores/web_search_providers` 时间列改 timestamptz；`created_by` 等用户引用 -> `bigint NULL`。
- `knowledge_bases`/`knowledges` 对 `models`/`vector_stores` 的引用已在 Task 3 改为 bigint。

**Steps**

- [ ] 片段测试：14 张表；`models.id`/`memory_items.id` bigint、`models.code` varchar(64) 且唯一；`memory_*.subject_id` varchar；`task_*` 无 sequence；时间列全部 timestamptz。
- [ ] 写 DDL + 索引；运行测试。
- [ ] 重新生成 RLS；确认所有 memory/task/model/vector/web 表策略。
- [ ] 提交 `feat(schema): 内存/模型/向量库 V1 DDL`。

### Task 6：组装 V1、删除旧迁移、清库工具

**Files**

- Modify：`migrations/versioned/V1__baseline.sql`（生成）
- Delete：`migrations/versioned/V2__*.sql` ~ `V14__*.sql`
- Create：`scripts/dev/db-reset-dev.sh`
- Modify：`deploy/db/README.md`
- Delete/归档：`deploy/db/prepare-paradedb-upgrade.sql`、`deploy/db/upgrade-smoke.sh`（未上线，不再需要 ParadeDB 原地升级）

**Steps**

- [ ] 运行 `python3 scripts/generators/assemble-v1-baseline.py`，生成 V1；`python3 scripts/generators/assemble-v1-baseline.py --check` 通过。
- [ ] 删除 V2~V14；`mvn -B clean` 清掉 `build/generated-migrations` 旧文件；确认 `build/generated-migrations` 只剩 V1。
- [ ] 写 `db-reset-dev.sh`：`docker compose down -v`（提示会删 dev 数据）-> `docker compose up -d postgres redis`；不用于生产。
- [ ] `SchemaBaselineContractTest` 在干净 Testcontainers 上通过（57 表、ID/时间/软删/RLS 全绿）。
- [ ] 更新 `deploy/db/README.md`：新 V1 不可升级，旧 dev 卷必须重建；删除 ParadeDB 升级段。
- [ ] 提交 `feat(schema): 组装新 V1 基线并移除历史迁移`。

### Task 7：`IdCodec` + customer 试点

**Files**

- Create：`backend/framework/src/main/java/com/ragagent/framework/persistence/IdCodec.java`
- Create：`backend/framework/src/test/java/com/ragagent/framework/persistence/IdCodecTest.java`
- Modify：`backend/framework/src/main/java/com/ragagent/framework/error/FrameworkCode.java`（`INVALID_ID`）
- Modify：`backend/framework/src/main/resources/i18n/messages*.properties`（7 语种）
- Modify：`customer/domain/Passport.java`、`Customer.java`
- Modify：`customer/repository/PassportRepository.java`、`CustomerRepository.java`
- Modify：`customer/mapper/PassportMapper.java`、`CustomerMapper.java`
- Modify：`customer/service/CustomerAccountService.java`、`CustomerAdminService.java`
- Modify：`customer/controller/CustomerAdminController.java`
- Modify：`customer/adapter/CustomerAccountAdapter.java`

**Interfaces**

- `IdCodec.required/optional/format` 见 3.5。
- `Passport.id`、`Customer.id`、`Customer.passportId` -> `Long`；`Passport.identifier/kind/credentialHash` 保持 `String`。
- `CustomerAdminController` 的 `{id}` 仍为 `String`，方法第一行 `long id = IdCodec.required(rawId, "id")`；响应 VO 由 assembler `IdCodec.format`。

**Steps**

- [ ] 写 `IdCodecTest`：合法、空、空白、非数字、溢出、0、负数；7 语种 key 存在。
- [ ] 写 `CustomerIdBoundaryTest`：接口传字符串 `"1"` 成功、传 `"abc"` 返回 400 + `1001001031`；响应 ID 为字符串。
- [ ] 改 customer 实体/仓储/服务/控制器；删除 `UUID.randomUUID`（customer 当前没有则跳过）。
- [ ] `mvn -B -pl backend/app -am test -Dtest='com.ragagent.customer.*'`；`SchemaBaselineContractTest` 仍绿。
- [ ] 提交 `feat(customer): ID 边界试点与 Long 主键`。

### Task 8：auth/tenant/user/audit 的 ID 迁移

**Files**

- `auth/domain/Tenant.java`、`User.java`、`AuthToken.java`、`TenantMember.java`、`TenantInvitation.java`
- `auth/apikey/domain/TenantAPIKey.java`
- `audit/domain/AuditLog.java`
- 对应 repository/mapper/service/controller/adapter
- `auth/service/account/JwtService.java`、`AuthService`、`TenantService`、`TenantCatalogService`
- `framework/tenant/TenantContext` 保持 `Long`；JWT claim 仍写字符串

**要点**

- `Tenant.id`、`User.id`、`AuthToken.id`、`TenantMember.id`、`TenantInvitation.id`、`TenantAPIKey.id`、`AuditLog.id` -> `Long`；`@TableId(ASSIGN_ID)`。
- `TenantMember.userId`、`AuthToken.userId`、`TenantInvitation.inviteeUserId/invitedBy`、`AuditLog.actorUserId/targetUserId` -> `Long`（可空用 `null`，不再用 `''`）。
- `TenantAPIKey.tenantId` 允许 `null`（平台 Key）；`TenantApiKeyService` 的解析逻辑保留。
- `JWT` claim 的 `userId/tenantId` 仍写字符串；读取后 `IdCodec.required`。
- `TenantStorageQuotaAdapter` 的 `adjustUsed` 仍走 Mapper，ID 为 `Long`。

**Steps**

- [ ] 写 `AuthIdIT`：登录 -> JWT 中 userId 为数字字符串 -> 用该串访问租户接口；`audit_logs.actor_user_id` 可空。
- [ ] 改实体/仓储/服务/控制器；删除 `UUID.randomUUID`（AuthToken/User 当前用 INPUT，改为 ASSIGN_ID）。
- [ ] 运行 auth/tenant/audit 测试 + `PostgresTenantIsolationIT`。
- [ ] 提交 `feat(auth): 租户/用户/审计 ID 统一为 bigint`。

### Task 9：knowledge 域 ID 迁移

**Files**

- `knowledge/domain/*`：`KnowledgeBase`、`Knowledge`、`Chunk`、`ChunkRevision`、`KnowledgeTag`、`KnowledgeTagRelation`、`KnowledgeProcessingSpan`、`Resource`、`ResourceBinding`、`ResourceAccessGrant`、`TemporaryDocument`
- `knowledge/wiki/domain/*`：`WikiPage`、`WikiPageRevision`、`WikiFolder`、`WikiPageIssue`
- 对应 repository/mapper/service/controller/assembler
- `retrieval-engine` 的 `IndexInfo/RetrieveParams` 保持 String；app 侧用 `IdCodec.format`

**要点**

- 16 张表的对象 ID -> `Long`；`Embedding` 的 `chunkId/knowledgeId/knowledgeBaseId` 在 `retrieval-engine` 内部保持 String（外部引擎 payload），进入 pgvector SQL 前解析为 `Long`。
- `KnowledgeBase` 的 `embeddingModelId/summaryModelId/vectorStoreId/storageBackendId/creatorId` -> `Long`；`config` JSON 中的模型 ID 仍为数字字符串。
- `Chunk.seqId` 保持 `Long`（显示序列）；`pre/next/parentChunkId` -> `Long`。
- `WikiPage.parentId?`/`folderId` -> `Long`；`ResourceBinding.ownerId` 保持 String（多态）。
- 更新 `ChunkAccessGuard`/检索过滤：对象 ID 用 `Long`，外部 payload 用 `String`。

**Steps**

- [ ] 写 `KnowledgeIdIT`：建 KB -> 文档 -> chunk -> 检索；断言语义不变，ID 响应为字符串。
- [ ] 改实体/仓储/服务/控制器；删除 `setId(UUID...)` 调用（搜索 `UUID.randomUUID`）。
- [ ] 运行 knowledge/wiki 测试 + `SchemaBaselineContractTest` + pgvector 检索 IT。
- [ ] 提交 `feat(knowledge): 知识域 ID 统一为 bigint`。

### Task 10：session 域 ID 迁移

**Files**

- `session/domain/conversation/Session.java`
- `session/domain/message/Message.java`、`MessageSuggestionSet.java`
- `session/repository/SessionRepository.java`、`MessageRepository.java`
- `session/mapper/SessionMapper.java`、`MessageMapper.java`、`MessageSuggestionMapper.java`
- `session/service/*`、`controller/*`、`assembler/*`
- `channel/api/SessionLastRequestState`（若含 ID）

**要点**

- `Session.id`、`Message.id`、`MessageSuggestionSet.id`、`MessageSuggestionEvent.id` -> `Long`。
- `Session.knowledgeBaseId/rerankModelId/summaryModelId`、`Message.sessionId/modelId` -> `Long`。
- `Session.agentId/userId`、`Message.agentId/userId` 保持 `String`（内建 Agent / 公共主体）。
- 删除 `SessionRepository`/`MessageRepository` 的 UUID 生成，改为 `ASSIGN_ID`；`deleted_at` 显式过滤保持不变。
- `MessageSuggestionSet` 的 `modelId` 改为 `Long`，响应 VO 格式化。

**Steps**

- [ ] 写 `SessionIdIT`：创建会话/消息/建议集，断言 ID 字符串、`agentId` 仍可为 `builtin-quick-answer`。
- [ ] 改实体/仓储/服务/控制器；运行 session 测试 + PG IT。
- [ ] 提交 `feat(session): 会话/消息 ID 统一为 bigint`。

### Task 11：Agent/MCP/渠道/数据源 ID 迁移

**Files**

- `agentmanagement/domain/CustomAgentEntity.java`、`skill/SkillEntity.java`、对应 repository/service/controller/assembler
- `mcp/domain/*`：`McpService`、`McpMetadata`、`McpOAuthClient`、`McpOAuthToken`、`McpToolApproval`
- `mcp/mapper/*`、`mcp/oauth/*`、`mcp/approval/*`
- `channel/domain/*`、`channel/mapper/*`、`channel/service/*`
- `datasource/domain/*`、`datasource/mapper/*`
- `storage/domain/*`（如需引用）

**要点**

- `CustomAgentEntity.id`、`SkillEntity.id` -> `Long`；`SkillEntity.slug` 保持自然键；`CustomAgentService` 删除 `setId(UUID)`。
- `McpService.id`、OAuth client/token/approval ID -> `Long`；`serviceId` -> `Long`；`clientId`/`userId`/`principalId` 保持字符串（外部 OAuth）。
- `EmbedChannel.id`、`ImChannel.id`、`ImChannelSession.id` -> `Long`；`agentId`/`userId`/`chatId`/`threadId` 保持字符串。
- `DataSource.id`、`SyncLog.id`/`dataSourceId` -> `Long`；外部文档 ID 保持字符串。
- `mcp_services`/`custom_agents`/`skills` 的 B 类内置语义不变；`tenantLine` 仍跳过共享目录语句。

**Steps**

- [ ] 写 `AgentMcpChannelIdIT`：自定义 Agent 用数字字符串、内建 Agent 仍可用；MCP 服务/审批/渠道 ID 为字符串；数据源同步日志 ID 为字符串。
- [ ] 改实体/仓储/服务/控制器；删除 UUID 生成。
- [ ] 运行对应域测试 + PG IT。
- [ ] 提交 `feat(agent,mcp,channel): 对象 ID 统一为 bigint`。

### Task 12：内存/收藏/模型/向量库/网页搜索/任务的 ID 迁移

**Files**

- `memory/domain/*`、`memory/repository/*`、`memory/mapper/*`
- `favorite/domain/*`、`favorite/mapper/*`
- `model/domain/*`、`model/mapper/*`
- `vectorstore/domain/*`、`vectorstore/mapper/*`
- `websearch/domain/*`、`websearch/mapper/*`
- `config/StartupTaskRecovery`、`knowledge/wiki/mapper/TaskPendingOpMapper`

**要点**

- `MemorySubject.id`、`MemoryItem.id`、`MemoryTopicStat.id`、`MemoryDocAffinity.id`、`MemoryTombstone.id` -> `Long`；`subjectId` 保持字符串；`knowledgeId/knowledgeBaseId/sessionId/sourceSessionId/sourceMessageId` -> `Long`。
- `MemoryItemEmbedding` 复合键保留；`itemId` -> `Long`；`modelId` -> `Long`（若为模型 ID）或字符串（若为外部 embedding 模型名，按 Task 0 清单）。
- `Model.id` -> `Long`；`ModelUsage` 查询返回的 `knowledgeBaseId` 等 -> `Long`。
- `VectorStore.id`、`WebSearchProvider.id` -> `Long`；`StorageBackend.id` -> `Long`。
- 收藏表复合键保留；`userId` 保持字符串（公共主体），`knowledgeBaseId/resourceId` -> `Long`。
- `task_pending_ops.id`/`task_dead_letters.id` -> `Long`；任务载荷中的 ID 字段仍为字符串（跨进程消息）。

**Steps**

- [ ] 写 `MemoryModelVectorIdIT`：记忆主体/条目、模型引用、向量库、网页搜索、收藏；断言 `subjectId` 字符串、对象 ID 字符串。
- [ ] 改实体/仓储/服务/控制器；删除 UUID 生成。
- [ ] 运行 memory/model/vectorstore/websearch/favorite 测试 + PG IT。
- [ ] 提交 `feat(memory,model,vectorstore): 对象 ID 统一为 bigint`。

### Task 13：JSON/YAML/外部边界 ID 审计

**Files**

- `backend/app/src/main/resources/agent/management/builtin_agents.yaml`
- `deploy/builtin_models.yaml.example`、`backend/app/src/main/java/com/ragagent/model/service/BuiltinModelsReconciler.java`
- `backend/app/src/main/resources/initialization/*`、`dataset/*`
- `agentmanagement/service/builtin/BuiltinAgentRegistry.java`
- `agentmanagement/service/CustomAgentService.java`、`AgentReadService.java`
- `knowledge`/`session` 的 jsonb 配置组装点
- `retrieval-engine` 的 `EngineTypes.IndexInfo`/`RetrieveParams`、`Elasticsearch/Milvus` 适配
- `mcp`/`channel` 的外部 payload

**要点**

- JSON 中的对象 ID 值统一为**数字字符串**，禁止 number（前端精度）；空值保持 `""`。
- 内建 Agent 的 `builtin-quick-answer` 等键保持字符串；自定义 Agent 的数字字符串与内建键共存。
- `builtin_models.yaml`：`id` 字段改为 `code`（稳定自然键），`BuiltinModelsReconciler` 按 `(tenant_id, code)` 对账；对账后取 `models.id` 写入 `knowledge_bases.embedding_model_id/summary_model_id`。
- 引擎 SPI 的 `IndexInfo.id/chunkId/knowledgeId/knowledgeBaseId` 保持 `String`；app 在调用前 `IdCodec.format`。
- 新增 `JsonIdReferenceTest`：扫描 `builtin_agents.yaml`、`builtin_models.yaml.example`、初始化 JSON、`custom_agents.config` 默认模板，断言对象 ID 值是空串或纯数字字符串，不出现 UUID/36 位格式；`models.code` 例外为任意 ≤64 字符串。

**Steps**

- [ ] 写 `JsonIdReferenceTest`（资源文件 + 代码内默认配置）；先红（现有 UUID/空值混用）。
- [ ] 改 YAML/JSON/默认模板与组装代码；确保 `AgentLookup`/`BuiltinAgentRegistry` 的虚拟 ID 不受影响。
- [ ] 运行 agent/knowledge/session 配置测试 + 前端契约测试。
- [ ] 提交 `feat(config): JSON/引擎边界 ID 统一为数字字符串`。

### Task 14：TestSchema、schema 对账、全量验证与文档

**Files**

- Modify：`backend/app/src/testFixtures/java/com/ragagent/TestSchema.java`
- Modify：`scripts/checks/check-schema-parity.py`（如类型归一化需要）
- Create：`backend/app/src/testFixtures/java/com/ragagent/TestIds.java`
- Modify：`docs/architecture/*`（生成器重跑）
- Modify：`docs/internal/HANDOFF.md`
- Modify：`README.md`（若技术栈/表数口径变化）

**要点**

- `TestSchema` 的 51 张代理键表全部 `BIGINT PRIMARY KEY`；6 张复合键表保留；`models/skills` 改 `BIGINT`；所有引用列按例外清单改/保留；所有时间列 `TIMESTAMP WITH TIME ZONE`；补 `deleted_at`。
- `TestIds.next()` -> `IdWorker.getId()`；`TestIds.nextString()` -> `Long.toString(...)`。把测试中 `UUID.randomUUID().toString()` 替换为 `TestIds.nextString()`（字符串场景）或 `TestIds.next()`（实体场景）。
- `check-schema-parity.py` 必须绿；如 H2 类型名与 PG 差异，改归一化函数，不要放宽检查。
- 运行：
  - `mvn -B process-test-classes`
  - `mvn -B clean verify`
  - `RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify`
  - `cd frontend && npm run type-check && npm test`
- 更新 `docs/architecture/packages.md`/`module-package-map.md`（如生成器受包影响）、HANDOFF 状态。

**Steps**

- [ ] 改 `TestSchema` 与 `TestIds`；`python3 scripts/checks/check-schema-parity.py` 先红后绿。
- [ ] 按失败测试批量修正 ID 断言/UUID 字面量；每修一个域跑该域测试。
- [ ] 全量 `mvn -B clean verify` 与 PG IT 绿；前端 type-check/test 绿。
- [ ] 提交 `test(schema): TestSchema 与全量测试适配新 V1` + `docs: 回写 V1 重建结果`。

## 5. 验收清单

1. 干净 PostgreSQL 17 容器执行 `V1__baseline.sql` 成功；`flyway_schema_history` 只有 V1。
2. 57 张表存在；51 张代理键表 `id` 为 `bigint`、无 default；6 张复合键表在 `schema-exceptions.json` 中；`models.code` 存在且 `(tenant_id, code)` 唯一。
3. 48 个 `tenant_id` 全部 `bigint`；3 张可空列语义不变；57 张表 RLS `ENABLE` + `FORCE`。
4. 不存在 `timestamp without time zone`；Java 域内无 `LocalDateTime` 新增。
5. 28 张软删表有 `deleted_at timestamptz`；软删表唯一索引全部含 `deleted_at IS NULL`。
6. 不存在 `uuid_generate_v4()` 主键默认；除 `chunks.seq_id`/`knowledge_tags.seq_id` 外无 PK sequence。
7. `SchemaBaselineContractTest`、`check-schema-parity.py`、`check-tenant-table-classification.py`、`check-tenant-rls-policies.py` 全绿。
8. HTTP 契约不变：OpenAPI 快照无路径/字段类型变化；前端 type-check 与单测绿。
9. `builtin_models.yaml` 使用 `code` 稳定键；按 code 对账后引用 bigint `models.id`；`.example` 与文档同步。
10. `mvn -B clean verify` 0 失败；`RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify` 0 失败/0 跳过（除环境不满足的显式跳过）。
11. 文档：`deploy/db/README.md` 明确“新 V1 不可升级，旧卷必须重建”；HANDOFF 记录执行状态与后续数据访问计划的衔接。

## 6. 风险与回退

| 风险 | 影响 | 缓解 |
|---|---|---|
| 57 张表手工重写出错（漏列/漏索引/默认值） | 启动或业务查询失败 | 以旧 V1 为列清单参考；每个 fragment 先在真实 PG 执行；`SchemaBaselineContractTest` + `check-schema-parity` 双门 |
| `Long` 改造遗漏 String 调用点 | 编译错误或运行时 `ClassCastException` | 按域编译器驱动；每域 IT；禁止通配 sed |
| JSON 中 ID 仍为 UUID/数字 number | Agent 配置引用失效或前端精度丢失 | Task 13 的 `JsonIdReferenceTest`；默认模板/YAML 全量扫描 |
| `sessions.user_id`/`agent_id` 被误改成 bigint | 匿名访客/内建 Agent 无法使用 | 例外清单 + `SchemaBaselineContractTest` + 会话 IT |
| 旧 dev 库直接启动 | Flyway checksum 失败 | `db-reset-dev.sh`；README 明确；CI/Testcontainers 干净库 |
| RLS 策略生成器与 V12 语义漂移 | 越权或平台内置行不可见 | 生成器以 V12 为参考；`check-tenant-rls-policies.py` 保持绿；真 PG 隔离矩阵 |
| H2 `TestSchema` 与 PG V1 漂移 | 测试假绿/假红 | `check-schema-parity.py` 进 `run-guards.sh`；收紧类型归一化 |

**回退**：

- 本方案在独立分支执行；回退 = 恢复旧 V1~V14 + 恢复旧卷/重建旧库 + revert 代码。
- 由于不做数据迁移，任何 pre-prod 数据必须先 dump 再清库；不接受在旧卷上直接切换。
- 单个域失败时只回退该域提交；V1 已切换后不能只回退 Java，必须同时回退 V1 与 TestSchema。

## 7. 工作量与执行顺序

| 阶段 | 内容 | 估算（1 人） |
|---|---|---:|
| A0 | Task 0~1 安全网/生成器 | 3~4 天 |
| A1 | Task 2~5 分域 DDL + RLS | 4~6 天 |
| A2 | Task 6 组装/清库/契约测试 | 1~2 天 |
| A3 | Task 7~8 试点 + auth | 3~4 天 |
| A4 | Task 9~12 业务域 ID | 8~12 天 |
| A5 | Task 13~14 JSON/TestSchema/全量 | 4~6 天 |
| 合计 | | **约 23~34 人日** |

建议执行顺序：**Task 0 -> 1 -> 2~5 -> 6 -> 7（试点）-> 8~12 -> 13 -> 14**。Task 7 完成后暂停评审，确认 `IdCodec + Long` 模式再批量推进。若与《数据访问层治理实施方案》并行，按第 8 节的域顺序交替：同一域先完成 ID 迁移，再迁 XML，避免二次改写。

## 8. 与数据访问治理的衔接

- 本方案的 Task 9~12 会改 13 个域的实体/仓储/Mapper 接口；数据访问方案的 XML 迁移会在同一批 Mapper 上重写 SQL。
- 推荐同一域内顺序：**ID 类型迁移（本方案）-> 注解 SQL 迁 XML（数据访问方案）-> 该域 PG IT**。
- 若两条线分开执行：先完成本方案全量，再执行数据访问方案；Mapper 注解 SQL 的 ID 参数在第二步会自然被 XML 替换，返工仅为接口签名，不产生行为变化。
- 两方案共享 `PostgresTenantIsolationInfra`、`SchemaBaselineContractTest`、`check-schema-parity.py`；任何一方改 schema 都必须先跑另一方门禁。
