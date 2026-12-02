# 数据访问层治理实施方案（注解 SQL → XML / Repository 收口 / 租户条件清零 / JdbcTemplate 白名单）

- 日期：2026-12-02
- 状态：待评审
- 对应蓝图：5.11、5.7.8、7.3、7.6
- 前置依赖：建议先执行《新 V1 基线重建与主键/时间/软删统一实施方案》；本方案按域与其交替执行
- 本方案性质：只规定实施方案；本文件形成时未修改 Java、SQL、应用配置，也未运行项目测试

## 0. 给实施 Agent 的执行约束

1. **一次只迁一个域**。不得把“全部注解 SQL 删掉 + 全部 JdbcTemplate 清零 + 删除 TenantFilterGuard”放在同一个提交。
2. **先写失败测试，再迁 SQL**。每个域至少要有：Mapper XML 可解析、该域最复杂 SQL 的真 PostgreSQL 用例、租户隔离用例。
3. **不改 SQL 语义**。迁 XML 是等价重写，不是顺手优化查询、改排序、改分页或改软删语义；需要改语义的另开任务。
4. **不改 HTTP 契约**。Mapper 出入参仍是 Entity/Condition/投影对象；不得借机把 VO 塞进 Repository。
5. **A/C 类租户表不写 `tenant_id` 条件**。B 类共享目录、D 类全局表、系统通道、retrieval-engine 索引谓词是显式例外，必须登记，不得“看起来像漏了”就删。
6. **不允许把 JdbcTemplate 换成 JdbcClient 就算治理完成**。两者都绕开 MyBatis/RLS 边界；目标是把域内数据访问收回 Repository/Mapper，只有白名单可以保留。
7. 本方案不引入新的 ORM、不升级 MyBatis-Plus、不引入 JobRunr/Sa-Token/Modulith；技术栈保持当前 `3.3.13` 基线。
8. 与《新 V1 基线重建》并行时，同一域先完成 ID 类型迁移（`Long`），再迁 XML；禁止同一 Mapper 同时做“注解 SQL 删除 + ID 类型变更 + 业务改写”三件事。

## 1. 目标与非目标

### 1.1 目标

1. **注解 SQL 清零**：`backend/app/src/main/java/**/mapper/*.java` 不再出现 `@Select`、`@Insert`、`@Update`、`@Delete`；自定义 SQL 全部进 `backend/app/src/main/resources/mapper/<domain>/*.xml`。
2. **Repository 收口**：Mapper 只能被 `repository` / `mapper` 包引用；12 个直接注入 Mapper 的 Adapter/Service 改为注入所属域的 Repository；删除 `MemoryTxTemplate` 这类为绕自调用而生的 bean。
3. **租户条件清零**：A/C 类租户表的 SQL 不再手写 `tenant_id`；由 `TenantLineInnerInterceptor` 自动注入 + RLS 兜底；B/D/系统通道例外登记并测试。
4. **JdbcTemplate 白名单**：`JdbcTemplate`/`JdbcClient` 只允许出现在 pgvector 检索、`DatabaseQueryTool` 只读工具、framework 数据源/守卫基础设施；其余 18 个实际使用文件中，除白名单外全部收回 Mapper/Repository/跨域 `api`。
5. **守卫可执行**：新增 4 个 Java 测试（无 SQL 注解、JdbcTemplate 白名单、Mapper 注入边界、租户条件清单），替代当前的文本守卫；最终删除 `scripts/check-mapper-annotations.py`。
6. **行为可验证**：`PostgresTenantIsolationIT` 从“tenant-line off + 手写条件”切换为“tenant-line auto + RLS”；每个域至少一个真 PG 用例覆盖复杂 SQL。

### 1.2 非目标

- 不一次性把 91 个 Repository 改成 `ServiceImpl`。本轮只要求“Mapper 访问入口收口 + 事务/锁规则 + 被触碰的单表聚合根优先继承 `ServiceImpl`”；未触碰的仓储登记在 HANDOFF，随域演进。
- 不删除 `SoftDeleteFilterGuard`/`FullTableWriteGuard`。软删显式过滤方案见《新 V1 基线重建》2.4。
- 不改 RLS 策略、表结构、ID 类型；这些属于基线方案。
- 不把外部检索引擎（ES/Milvus）的查询改成 MyBatis；它们不受 RLS 保护，仍由知识库归属校验负责。
- 不重写所有测试；只新增/调整被迁域的 Mapper/Repository 测试。
- 不追求 `scripts/` 下所有 Python 守卫清零；本方案只删除注解 SQL 守卫，RLS/schema 守卫保留。

## 2. 已核实现状

### 2.1 注解 SQL 分布（298 个方法 / 37 个文件）

| 域 | 方法数 | Mapper 文件 |
|---|---:|---|
| memory | 85 | 7（`MemoryItemMapper` 24、`MemoryTopicStatMapper` 14、`MemorySubjectMapper` 11、`MemoryItemEmbeddingMapper` 10、`MemoryDocAffinityMapper` 10、`MemoryExtractionSessionMapper` 9、`MemoryTombstoneMapper` 7） |
| knowledge | 80 | 7（`WikiPageMapper` 31、`KnowledgeTagMapper` 23、`WikiFolderMapper` 8、`WikiPageRevisionMapper` 7、`TaskPendingOpMapper` 4、`ChunkMapper` 4、`WikiPageIssueMapper` 3） |
| mcp | 26 | 5（`McpMetadataMapper` 7、`McpServiceMapper` 6、`McpToolApprovalMapper` 5、`McpOAuthTokenMapper` 5、`McpOAuthClientMapper` 3） |
| channel | 24 | 3（`ImChannelMapper` 10、`EmbedChannelMapper` 8、`ChannelSessionMapper` 6） |
| session | 22 | 3（`SessionMapper` 12、`MessageMapper` 7、`MessageSuggestionMapper` 3） |
| auth | 13 | 2（`TenantAPIKeyMapper` 12、`TenantMapper` 1） |
| datasource | 12 | 2（`SyncLogMapper` 7、`DataSourceMapper` 5） |
| agentmanagement | 10 | 2（`CustomAgentMapper` 5、`AgentQuestionMapper` 5） |
| customer | 8 | 2（`CustomerMapper` 7、`PassportMapper` 1） |
| websearch | 6 | 1（`WebSearchProviderMapper` 6） |
| vectorstore | 6 | 1（`VectorStoreMapper` 6） |
| favorite | 4 | 1（`UserResourceFavoriteMapper` 4） |
| model | 2 | 1（`ModelUsageMapper` 2） |
| **合计** | **298** | **37** |

SQL 形态（按文本命中，非精确语句数）：`<script>` 72 处、`ON CONFLICT` 26 处、`jsonb` 46 处、`vector` 41 处、`FOR UPDATE` 3 处、`SKIP LOCKED` 1 处、`COUNT(` 30 处。迁移时按“复杂 SQL 优先”处理，不要把 72 个 `<script>` 原样塞进 XML；用 `<if>/<foreach>/<choose>` 重写。

### 2.2 JdbcTemplate / JdbcClient（21 个文本命中；3 个仅注释/package-info，18 个实际使用）

| 文件 | 当前用途 | 处置 |
|---|---|---|
| `retrieval-engine/.../pgvector/PgVectorRetrieveRepository` | pgvector 向量检索、`<=>`、索引条件 | **白名单** |
| `retrieval-engine/.../pgvector/PgVectorEngineRepository` | pgvector 写入/重建/索引维护 | **白名单** |
| `retrieval-engine/.../VectorStoreService` | 读 `vector_stores` 连接配置 | **迁出**：`spi/VectorStoreConfigPort`，app 实现 |
| `framework/persistence/TenantFilterGuard` | 仅注释提及 JdbcTemplate；运行期拦截器 | 非数据访问；最终删除该 guard（见 Task 12） |
| `framework/persistence/DatabaseDialects` | 方言探测 | 基础设施；H2 分支清理后保留/删除 |
| `config/TenantDataSourceWiring` | 构造工具只读 DataSource/JdbcTemplate | 基础设施白名单 |
| `config/EngineAssemblyConfig` | 把 JdbcTemplate 注入 pgvector 引擎 | 装配白名单 |
| `agenttools/sql/DatabaseQueryTool`、`session/qa/tool/AgentToolDataBackends` | 受控 SQL / DuckDB 工具 | **工具白名单**（只读账号 + statement_timeout + RLS） |
| `session/qa/tool/AgentToolKbBackends` | 知识库 grep 直查 `chunks/knowledges` | **迁出**：knowledge `api` 的 grep 端口 |
| `session/qa/agent/AgentWebPages` | 网页引用统计直查 | **迁出**：websearch/knowledge `api` |
| `knowledge/repository/KnowledgeSpanRepository` | Span 批量 upsert/查询 | **迁 XML** |
| `knowledge/service/HousekeepingService` | 系统维护清理（无租户谓词） | **迁 XML + 系统通道** |
| `knowledge/recovery/KnowledgeStartupRecovery` | 启动恢复（无租户谓词） | **迁 XML + 系统通道** |
| `config/StartupTaskRecovery` | 启动任务恢复（无租户谓词） | **迁 XML + 系统通道** |
| `auth/adapter/TenantStorageQuotaAdapter` | `UPDATE tenants SET storage_used` | **迁 TenantMapper XML** |
| `agentmanagement/skill/SkillCatalogService` | agent 配置 jsonb 引用检查 | **迁 SkillRepository/Mapper XML** |
| `storage/repository/StorageBackendRepository` | `JdbcClient` 方言 SQL | **迁 Mapper XML** |
| `storage/repository/ResourceRepository` | `JdbcClient` 方言 SQL；含跨域 `UPDATE tenants` | **迁 Mapper XML + tenant api** |
| `vectorstore/service/VectorStoreConfigService` | 引用计数查询 knowledge_bases | **迁跨域引用端口** |
| `agentmanagement/skill/mapper/SkillMapper` | 仅注释提及，无实际 JdbcTemplate 字段 | 不处理；守卫按实际依赖判定 |
| `storage/repository/package-info` | 仅文档提及 | 不处理 |

实际使用 `JdbcTemplate`/`JdbcClient` 的文件是 **18 个**；`TenantFilterGuard`、`SkillMapper` 与 `storage/repository/package-info` 只是注释/package-info 命中。

### 2.3 直接注入 Mapper 的非 Repository 类（12 个）

| 类 | 直接注入 | 收口去向 |
|---|---|---|
| `agentmanagement/adapter/AgentLookupAdapter` | `CustomAgentMapper` | `CustomAgentRepository` |
| `agentmanagement/skill/SkillCatalogService` | `SkillMapper` + JdbcTemplate | 新增 `SkillRepository`（含引用检查） |
| `auth/adapter/AdminUserAdapter` | `UserMapper`、`AuthTokenMapper` | `UserRepository`/`AuthTokenRepository` |
| `auth/adapter/TenantStorageQuotaAdapter` | `TenantMapper` + JdbcTemplate | `TenantRepository.adjustStorageUsed` |
| `knowledge/adapter/KnowledgeBaseLookupAdapter` | `KnowledgeBaseMapper` | `KnowledgeBaseRepository` |
| `mcp/oauth/OAuthManager` | `McpServiceMapper` | `McpServiceRepository` |
| `mcp/oauth/wiring/McpOAuthWiring` | `McpServiceMapper`（装配） | 改为注入 `McpServiceRepository` |
| `memory/adapter/CustomerMemoryErasureAdapter` | `MemorySubjectMapper`、`MemoryItemEmbeddingMapper` | `MemoryRepository` |
| `memory/adapter/CustomerMemoryStatsAdapter` | `MemorySubjectMapper` | `MemoryRepository` |
| `model/adapter/ModelCatalogAdapter` | `ModelMapper` | `ModelRepository` |
| `session/adapter/CustomerActivityAdapter` | `SessionMapper` | `SessionRepository` 统计方法 |
| `session/adapter/CustomerSessionErasureAdapter` | `SessionMapper` | `SessionRepository.deleteByCustomer` |

> `session/qa/sse/JsonSseFrameSink` 与 `knowledge/task/ingest/KnowledgeImageOcr` 只注入 Jackson `ObjectMapper`，不是 MyBatis Mapper，不计入本表。

### 2.4 当前租户注入边界

- `application.yml`：`ragagent.persistence.tenant-line: ${RAGAGENT_TENANT_LINE:auto}`；生产默认 auto。
- `TenantLineSqlHandler`：
  - D 类表 `users/auth_tokens/passports/system_settings/tenants` 不注入；
  - B 类表 `skills/models/mcp_services/custom_agents` 只有 `SharedCatalogStatements` 登记的 8 条读语句跳过注入，其余照常注入；
  - INSERT 已显式写 `tenant_id` 时不再加列。
- `TenantFilterGuard`：默认 `enforce`，当前 `ALLOWED_STATEMENTS` 73 条；只探测 SELECT 主查询，解析失败 fail-open；不保护 JdbcTemplate。
- `PostgresTenantIsolationIT` 当前主测试组合是 **tenant-line off + Guard enforce + 软删 Guard**，用于证明“手写条件 + Guard + RLS”自足；`PostgresTenantLineAutoIT` 单独覆盖 auto。迁移后主测试必须切到 **auto + RLS**。

## 3. 目标结构

### 3.1 XML Mapper 布局

```
backend/app/src/main/resources/mapper/
├── auth/
│   ├── TenantMapper.xml
│   └── TenantAPIKeyMapper.xml
├── knowledge/
│   ├── ChunkMapper.xml
│   ├── KnowledgeTagMapper.xml
│   └── wiki/
│       ├── WikiPageMapper.xml
│       └── ...
├── memory/
│   ├── MemoryItemMapper.xml
│   └── ...
└── ...
```

- XML `namespace` 与 Mapper 接口全限定名一致。
- 每个 XML 有 `BaseResultMap`（实体）或 `Base_Column_List`；jsonb 列在 `resultMap` 里显式挂 TypeHandler。
- 不用 `SELECT *`；列清单显式写出，新增列时同步。
- 动态 SQL 用 `<if>/<foreach>/<choose>`；不再用 `@Select("<script>...")`。
- 参数用 `@Param` 命名（多参数）或实体/Condition 对象；不返回 `Map<String,Object>`。
- 方法名表达业务含义：`markParsing`、`claimNextPending`、`archiveExpired`；不用 `updatePartial`/`updateRow`/`setOwnerId`。

### 3.2 MyBatis 配置

`backend/app/src/main/resources/application.yml`：

```yaml
mybatis-plus:
  mapper-locations: classpath*:/mapper/**/*.xml
  configuration:
    map-underscore-to-camel-case: true
  global-config:
    db-config:
      id-type: assign_id        # 与基线方案一致；新实体默认雪花
```

- `@TableName(autoResultMap = true)` 保留，供 `BaseMapper` 复用 jsonb TypeHandler；XML 的 `resultMap` 不依赖它，但仍显式挂 handler。
- 不启用 `@TableLogic`；软删仍显式 `deleted_at IS NULL` + `SoftDeleteFilterGuard`。
- `TenantLineInterceptor` 仍最先执行；`TenantFilterGuard` 在迁移期保留，Task 12 删除。

### 3.3 租户条件策略

| 表类 | SQL 中是否写 `tenant_id` | 机制 |
|---|---|---|
| A 普通租户表 | **不写** | `TenantLine` 自动注入 SELECT/UPDATE/DELETE；INSERT 由插件补列；RLS 兜底 |
| B 共享目录表（`skills/models/mcp_services/custom_agents`） | **只允许登记语句写** | 本租户 + 平台内置；`SharedCatalogStatements` 保留，语句 ID 不变 |
| C 租户主体表（`tenants`） | **不写** | `TenantLine` 不注入，走系统通道；RLS 按 `id` |
| D 全局表（`users/auth_tokens/passports/system_settings`） | **不写** | 系统通道；RLS `system_only` |
| 系统维护/启动恢复 | **不写** | `TenantSystemScope`/`@IgnoreTenant`；`TenantLineSqlHandler` 在系统作用域跳过注入；RLS `ragagent_system_scope()` |
| retrieval-engine pgvector | **保留** `tenant_id`/`knowledge_base_id` | 索引命中谓词，不受 MyBatis 插件保护；RLS 兜底 |

**系统作用域跳过注入**：在 `TenantLineSqlHandler.ignoreTable` 开头增加：

```java
if (TenantDatabaseScope.isSystem()) {
    return true;
}
```

这是把启动恢复/维护任务从 `JdbcTemplate` 迁回 Mapper 的前提；必须配 `TenantLineSystemScopeTest`（系统作用域无租户条件可执行；普通作用域仍注入）。

**B 类语句 ID 保持不变**：

- `com.ragagent.model.mapper.ModelMapper.selectOne/selectList`
- `com.ragagent.agentmanagement.skill.mapper.SkillMapper.selectOne/selectList`
- `com.ragagent.mcp.mapper.McpServiceMapper.getByIdForTenant/listForTenant/listEnabledForTenant/listByIdsForTenant`

迁 XML 时如果改了 statement id，必须同步 `SharedCatalogStatements`，否则平台内置行会被隐藏或 SQL 被重复加条件。

### 3.4 JdbcTemplate 白名单

允许保留 `JdbcTemplate`/`JdbcClient` 的包/类：

1. `com.ragagent.retrieval.engine.pgvector..`（pgvector 检索/写入）。
2. `com.ragagent.agenttools.sql.DatabaseQueryTool` 与 `com.ragagent.session.qa.tool.AgentToolDataBackends` 两个类（受控 SQL 工具；只读账号 + `statement_timeout` + RLS）。
3. `com.ragagent.framework.persistence..`（数据源绑定、方言探测、守卫基础设施）。
4. `com.ragagent.config..`（装配：把 JdbcTemplate 注入 pgvector 引擎；不直接执行业务 SQL）。
5. 测试代码。

其余主码禁止字段/构造器依赖 `JdbcTemplate`/`JdbcClient`；ArchUnit 测试按包白名单校验。

### 3.5 Repository 收口规则

1. **Mapper 只被 Repository 引用**：Controller/Service/Adapter 不得直接注入 `*Mapper`；需要数据时调用所属域 Repository 或跨域 `api`。
2. **每张表一个写属主**：写操作只出现在属主域 Repository；跨域只读走 `api`。
3. **事务在 Service 公开方法上**：Repository 提供 `lockXxx` 行锁方法，Service 在事务内调用；删除 `MemoryTxTemplate`。
4. **单表聚合根**：被本轮触碰的仓储优先 `extends ServiceImpl<Mapper, Entity>`；多表聚合仍组合注入 Mapper。未触碰的 91 个仓储不在本轮机械改造；在 HANDOFF 登记余量。
5. **跨域引用计数**：`model`/`vectorstore`/`storage` 需要“哪些知识库引用了我”时，在各自 `api` 声明 `ModelReferenceProvider`/`VectorStoreReferenceProvider`/`StorageReferenceProvider`，由 knowledge 实现；禁止直接查 `knowledge_bases`。
6. **JdbcTemplate 例外**：`VectorStoreService`（engine）改为 `spi/VectorStoreConfigPort`；`StorageBackendRepository`/`ResourceRepository` 的 `UPDATE tenants` 改走 tenant `api`；`AgentToolKbBackends` 的 grep 改走 knowledge `api`。

## 4. 任务分解

> 每个任务以“失败测试 -> 迁 SQL -> 该域测试 -> PG IT -> 提交”执行。每个任务结束必须保持 `mvn -B -pl backend/app -am test-compile` 通过；全量 `verify` 在 Task 13 收口。

### Task 0：基线与失败守卫

**Files**

- Create：`backend/app/src/test/java/com/ragagent/arch/MapperSqlAnnotationsTest.java`
- Create：`backend/app/src/test/java/com/ragagent/arch/JdbcTemplateWhitelistTest.java`
- Create：`backend/app/src/test/java/com/ragagent/arch/DirectMapperInjectionTest.java`
- Create：`backend/app/src/test/java/com/ragagent/arch/TenantConditionManifestTest.java`
- Create：`scripts/tenant-sql-exceptions.json`
- Modify：`docs/internal/HANDOFF.md`（登记起点数字与余量）

**Interfaces**

- `MapperSqlAnnotationsTest`：`noMethods().that().areDeclaredInClassesThat().resideInAPackage("..mapper..").should().beAnnotatedWith(Select/Insert/Update/Delete.class)`。
- `JdbcTemplateWhitelistTest`：`noClasses().that().resideOutsideOfPackages(白名单).should().dependOnClassesThat().areAssignableTo(JdbcTemplate/JdbcClient.class)`。
- `DirectMapperInjectionTest`：`noClasses().that().resideOutsideOfPackages("..repository..", "..mapper..").should().dependOnClassesThat().haveSimpleNameEndingWith("Mapper")`。
- `TenantConditionManifestTest`：扫描 `backend/app/src/main/resources/mapper/**/*.xml` 与迁移期剩余的注解 SQL；任何 `tenant_id` 字样必须对应 `scripts/tenant-sql-exceptions.json` 的 statement id。
- `tenant-sql-exceptions.json` 初始登记 B/D/系统通道/共享目录语句；只许减不许增。

**Steps**

- [ ] 写四个测试，当前应失败：注解 SQL 298 个方法、JdbcTemplate 18 个实际使用文件（21 个文本命中，3 个仅注释/package-info）、直接注入 Mapper 12 个类、租户条件基线非空。
- [ ] 生成 `tenant-sql-exceptions.json` 初始清单（从当前 73 条 Guard 白名单 + `SharedCatalogStatements` 8 条 + 系统通道）。
- [ ] `mvn -B -pl backend/app -am test -Dtest='com.ragagent.arch.*'` 预期红；记录失败计数到 HANDOFF。
- [ ] 提交 `test(arch): 数据访问治理四条守卫与租户条件基线`。

### Task 1：XML 基础设施 + favorite 试点

**Files**

- Modify：`backend/app/src/main/resources/application.yml`（`mapper-locations`）
- Create：`backend/app/src/main/resources/mapper/favorite/UserResourceFavoriteMapper.xml`
- Modify：`favorite/mapper/UserResourceFavoriteMapper.java`（删除 4 个注解 SQL）
- Create：`backend/app/src/test/java/com/ragagent/mapper/MapperXmlContractTest.java`
- Modify：`backend/app/src/test/java/com/ragagent/persistence/PostgresTenantIsolationIT.java`（切到 tenant-line auto）
- Modify：`backend/app/src/test/java/com/ragagent/persistence/PostgresTenantLineAutoIT.java`（扩为迁移期主隔离用例）
- Modify：`run-guards.sh`（如需要新增 XML 解析检查；本任务先不加）

**Interfaces**

- `MapperXmlContractTest` 用 MyBatis `XMLMapperBuilder` 解析所有 XML；断言 namespace 对应接口存在、无重复 statement id、无未解析的 `resultMap`。
- `UserResourceFavoriteMapper` 只保留 `BaseMapper` + 4 个方法声明；XML 实现 `selectByUserAndResource`、`insertIgnore`、`delete`、`listByUser`（以实际方法名为准）。

**Steps**

- [ ] 写 `MapperXmlContractTest`，当前无 XML，预期空/失败（先让它能扫描到 `mapper/` 目录）。
- [ ] 把 `PostgresTenantIsolationIT` 切到 `tenant-line auto`（手写条件仍在时，插件再叠一条同值条件不影响结果；迁完后自然只剩插件条件）。
- [ ] 把 `PostgresTenantLineAutoIT` 扩成迁移期主隔离用例：`tenant-line auto` + RLS + A/B/D 三类代表查询；每个域迁完后都跑它，不等到 Task 12。
- [ ] 写 favorite XML，删除注解 SQL；`mvn -B -pl backend/app -am test -Dtest='com.ragagent.favorite.*,com.ragagent.mapper.*'`。
- [ ] `TenantConditionManifestTest` 只允许 favorite 的例外（如有）；favorite 是 A 类表，预期 `tenant_id` 清零。
- [ ] 提交 `refactor(favorite): 注解 SQL 迁 XML（试点）`。

### Task 2：小域批量（model / vectorstore / websearch / customer）

**Files**

- `model/mapper/ModelUsageMapper.java` + `mapper/model/ModelUsageMapper.xml`（2 个方法）
- `vectorstore/mapper/VectorStoreMapper.java` + XML（6 个方法；jsonb TypeHandler）
- `websearch/mapper/WebSearchProviderMapper.java` + XML（6 个方法）
- `customer/mapper/CustomerMapper.java`、`PassportMapper.java` + XML（8 个方法）

**要点**

- `ModelUsageMapper` 是 B 类 `models` 的共享目录读；保留本租户 + `is_builtin` 条件，登记 `SharedCatalogStatements`（若语句 id 属于 model mapper）。
- `PassportMapper` 是 D 类全局身份；`@IgnoreTenant`/系统通道保留，无 tenant 条件。
- `CustomerMapper` A 类：删除手写 `tenant_id`；由 TenantLine 注入。
- `VectorStoreMapper`/`WebSearchProviderMapper` A 类：jsonb 列在 `resultMap` 显式挂 TypeHandler；删除手写 `deleted_at`？不，软删显式保留。

**Steps**

- [ ] 每个域先加/扩 PG IT：model 的 usage 查询、vectorstore jsonb 往返、websearch jsonb、customer 的 passport 系统读 + customer 租户读。
- [ ] 迁 4 个 XML；删除 22 个注解 SQL 方法。
- [ ] 更新 `tenant-sql-exceptions.json`：只保留 model 的 B 类语句；其余 A/D 按规则。
- [ ] 跑四域测试 + `PostgresTenantLineAutoIT`（auto + RLS）。
- [ ] 提交 `refactor(model,vectorstore,websearch,customer): 注解 SQL 迁 XML（小域批）`。

### Task 3：auth / datasource / agentmanagement

**Files**

- `auth/apikey/mapper/TenantAPIKeyMapper.java`（12）+ `auth/mapper/TenantMapper.java`（1）
- `datasource/mapper/SyncLogMapper.java`（7）+ `DataSourceMapper.java`（5）
- `agentmanagement/mapper/CustomAgentMapper.java`（5）+ `AgentQuestionMapper.java`（5）
- 对应 XML

**要点**

- `TenantAPIKeyMapper`：平台 Key 的 `tenant_id IS NULL` 语义保留；平台 Key 查询走系统通道；租户 Key 查询由 TenantLine 注入。
- `TenantMapper.adjustStorageUsed`（原 JdbcTemplate）迁 XML；`UPDATE tenants SET storage_used=...` 是 C 类主键条件，不要加 tenant_id。
- `CustomAgentMapper` 是 B 类共享目录；保留 `is_builtin`/`tenant_id IS NULL` 条件；语句 id 与 `SharedCatalogStatements` 对齐。
- `AgentQuestionMapper` 的候选 chunk 查询跨 knowledge 表？当前在 agentmanagement；若直接查 `chunks`，改为 knowledge `api`，不在本任务硬迁。
- `SyncLogMapper` 的 jsonb `result` 列挂 TypeHandler；`DataSourceMapper` A 类删除 tenant 条件。

**Steps**

- [ ] 加/扩 PG IT：API Key 平台/租户两条路径、storage quota 更新、custom agent 内置/租户读、data source/sync log jsonb。
- [ ] 迁 35 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；B 类只留登记语句。
- [ ] 跑 auth/datasource/agentmanagement 测试 + PG IT。
- [ ] 提交 `refactor(auth,datasource,agentmanagement): 注解 SQL 迁 XML`。

### Task 4：session / channel

**Files**

- `session/mapper/SessionMapper.java`（12）、`MessageMapper.java`（7）、`MessageSuggestionMapper.java`（3）
- `channel/mapper/ImChannelMapper.java`（10）、`EmbedChannelMapper.java`（8）、`ChannelSessionMapper.java`（6）
- 对应 XML

**要点**

- `SessionMapper`/`MessageMapper` 的 9 个 jsonb 列、`agent_config/context_config/summary_parameters` 等必须在 `resultMap` 显式挂 TypeHandler；`MessageMapper` 的 artifacts 投影行用 `<resultMap>` 或专用投影。
- `MessageSuggestionMapper` 的 `ON CONFLICT` 保留；删除 H2 方言分支（`DatabaseDialects`），统一 PostgreSQL 语法。
- `Session`/`Message` 的 `agent_id`、`user_id` 是公共字符串引用；不要加 tenant 条件，也不要把它们当对象 ID。
- `SessionRepository` 的 owner scope（`user_id = ? OR user_id IS NULL OR user_id = ''`）保留业务语义；不属于租户隔离条件。
- 渠道表的 `agent_id` 允许内建键；`ImChannelMapper` 的 10 个方法中有 B 类 `mcp_services`? 无；按 A 类处理。

**Steps**

- [ ] 加/扩 PG IT：会话列表 owner scope、消息 jsonb 往返、建议集 ON CONFLICT、渠道 CRUD、`ChannelSession` 唯一键。
- [ ] 迁 46 个方法；删除 `<script>` 注解，XML 用 `<if>/<foreach>`。
- [ ] 更新 `tenant-sql-exceptions.json`；A 类 `tenant_id` 清零。
- [ ] 跑 session/channel 测试 + PG IT。
- [ ] 提交 `refactor(session,channel): 注解 SQL 迁 XML`。

### Task 5：mcp

**Files**

- `mcp/mapper/McpMetadataMapper.java`（7）、`McpServiceMapper.java`（6）、`McpToolApprovalMapper.java`（5）、`McpOAuthTokenMapper.java`（5）、`McpOAuthClientMapper.java`（3）
- 对应 XML

**要点**

- `McpServiceMapper` 是 B 类共享目录；`getByIdForTenant/listForTenant/listEnabledForTenant/listByIdsForTenant` 的 statement id 必须保持不变（`SharedCatalogStatements` 依赖）。
- `McpMetadataMapper`/`McpOAuthTokenMapper`/`McpOAuthClientMapper` 的 `ON CONFLICT ... DO UPDATE` 原样迁 XML；`synced_at` 版本护栏保留。
- `McpToolApprovalMapper` 的审批状态机 SQL 保留；软删？当前不软删。
- OAuth 外部 `client_id/user_id/principal_id` 保持字符串。

**Steps**

- [ ] 加/扩 PG IT：metadata upsert、OAuth token upsert、approval 状态迁移、B 类服务读。
- [ ] 迁 26 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；B 类 4 条语句保留，其余 A 类清零。
- [ ] 跑 mcp 测试 + PG IT。
- [ ] 提交 `refactor(mcp): 注解 SQL 迁 XML`。

### Task 6：knowledge（wiki 部分，53 个方法）

**Files**

- `knowledge/wiki/mapper/WikiPageMapper.java`（31）
- `WikiFolderMapper.java`（8）
- `WikiPageRevisionMapper.java`（7）
- `TaskPendingOpMapper.java`（4）
- `WikiPageIssueMapper.java`（3）
- 对应 XML

**要点**

- `WikiPageMapper` 是最大单文件；按“页面 CRUD / 树查询 / 链接图 / 统计 / 维护”拆 XML `<sql>` 片段，不要一个 31 条语句的巨块。
- `TaskPendingOpMapper` 的 `FOR UPDATE SKIP LOCKED` 保留；这是知识库任务队列的领取语义。
- `WikiPageRevision` 的唯一索引 `(page_id, version)` 不软删（revision 是追加表）；SQL 不要误加 `deleted_at`。
- `WikiFolder`/`WikiPage` 是 A 类；删除手写 `tenant_id`。
- jsonb 列（如有）挂 TypeHandler。

**Steps**

- [ ] 加/扩 PG IT：wiki 页面树、版本追加、任务领取 `SKIP LOCKED`、页面软删。
- [ ] 迁 53 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；A 类清零。
- [ ] 跑 wiki 测试 + PG IT。
- [ ] 提交 `refactor(knowledge): Wiki Mapper 注解 SQL 迁 XML`。

### Task 7：knowledge（tag/chunk，27 个方法）

**Files**

- `knowledge/mapper/KnowledgeTagMapper.java`（23）
- `knowledge/mapper/ChunkMapper.java`（4）
- 对应 XML

**要点**

- `KnowledgeTagMapper` 的引用统计/seq_id/软删唯一键查询保留；`selectSeqIdById` 等返回 `Long`（若基线已改 ID）。
- `ChunkMapper` 的 `chunks` 表 `seq_id` 生成、软删过滤、`knowledge_id/knowledge_base_id` 条件保留**索引谓词**；`tenant_id` 不写（A 类）。
- `KnowledgeTagMapper` 的 `tenant_id` 不写；`seq_id` 仍用 sequence。
- 所有分页查询用现有 `PageRequests`/`PageResult` 语义，不在 XML 里手写 limit/offset 之外的新分页。

**Steps**

- [ ] 加/扩 PG IT：标签引用计数、分页、chunk 软删/重建。
- [ ] 迁 27 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；A 类清零。
- [ ] 跑 knowledge 测试 + PG IT。
- [ ] 提交 `refactor(knowledge): 标签/分块 Mapper 注解 SQL 迁 XML`。

### Task 8：memory（item/topic/subject，49 个方法）

**Files**

- `memory/mapper/MemoryItemMapper.java`（24）
- `MemoryTopicStatMapper.java`（14）
- `MemorySubjectMapper.java`（11）
- 对应 XML

**要点**

- `MemoryItemMapper` 的 4 条注释语义（`notExpired` 括号、`id DESC` 破平局、`COALESCE`、子查询 scope）必须原样保留；XML 注释写清楚。
- `MemorySubjectMapper` 的 `SELECT ... FOR UPDATE` 保留；行锁方法命名 `lockBySubject`。
- `MemoryTopicStatMapper` 的 `ON CONFLICT DO NOTHING` 保留。
- `subject_id` 是公共主体字符串；`tenant_id` A 类不写；`knowledge_id` 等对象 ID 随基线方案变 `Long`。
- `MemoryTxTemplate` 不在本任务删除（Task 11）。

**Steps**

- [ ] 加/扩 PG IT：活跃条目排序、容量归档、行锁、topic upsert、向量积压子查询。
- [ ] 迁 49 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；A 类清零。
- [ ] 跑 memory 测试 + PG IT。
- [ ] 提交 `refactor(memory): 条目/主题/主体 Mapper 注解 SQL 迁 XML`。

### Task 9：memory 其余（36 个方法）

**Files**

- `MemoryItemEmbeddingMapper.java`（10）
- `MemoryDocAffinityMapper.java`（10）
- `MemoryExtractionSessionMapper.java`（9）
- `MemoryTombstoneMapper.java`（7）
- 对应 XML

**要点**

- 复合键表（`memory_item_embeddings`、`memory_extraction_sessions`）的 SQL 不引入 `id`；保留复合条件。
- `memory_item_embeddings` 的 vector/halfvec 列不在 MyBatis 映射？若只读写 `bytea`/`halfvec`，保持 JdbcTemplate 或挂专用 TypeHandler；本域若必须保留 JdbcTemplate，登记白名单并说明（优先 TypeHandler + XML）。
- `MemoryExtractionSessionMapper` 的游标/失败区间查询保留；`subject_id` 字符串、`session_id` Long。
- `MemoryTombstoneMapper` 的 `ON CONFLICT`/指纹查询保留。

**Steps**

- [ ] 加/扩 PG IT：embedding upsert、affinity 统计、extraction 游标、tombstone 去重。
- [ ] 迁 36 个方法；删除注解 SQL。
- [ ] 更新 `tenant-sql-exceptions.json`；A 类清零。
- [ ] 跑 memory 测试 + PG IT。
- [ ] 提交 `refactor(memory): 向量/亲和/抽取 Mapper 注解 SQL 迁 XML`。

### Task 10：JdbcTemplate 收敛

**Files**

- Modify：`retrieval-engine/src/main/java/com/ragagent/retrieval/engine/VectorStoreService.java`
- Create：`retrieval-engine/src/main/java/com/ragagent/retrieval/spi/VectorStoreConfigPort.java`
- Create：`app/vectorstore` 侧实现（读 `vector_stores` 配置）
- Modify：`app/.../auth/adapter/TenantStorageQuotaAdapter.java`
- Modify：`app/.../knowledge/repository/KnowledgeSpanRepository.java`
- Modify：`app/.../knowledge/service/HousekeepingService.java`
- Modify：`app/.../knowledge/recovery/KnowledgeStartupRecovery.java`
- Modify：`app/.../config/StartupTaskRecovery.java`
- Modify：`app/.../storage/repository/StorageBackendRepository.java`
- Modify：`app/.../storage/repository/ResourceRepository.java`
- Modify：`app/.../vectorstore/service/VectorStoreConfigService.java`
- Modify：`app/.../agentmanagement/skill/SkillCatalogService.java`
- Modify：`app/.../session/qa/tool/AgentToolKbBackends.java`
- Modify：`app/.../session/qa/agent/AgentWebPages.java`
- Modify：`framework/persistence/TenantLineSqlHandler.java`（system scope skip）
- Create：`app/src/test/java/com/ragagent/persistence/TenantLineSystemScopeTest.java`

**要点**

- `VectorStoreService`：定义 `spi/VectorStoreConfigPort`（`VectorStoreConnectionConfig config(long id)`），app 用 `VectorStoreRepository` 实现；engine 不再直查业务表。
- `TenantStorageQuotaAdapter`：`adjustUsed` 改 `TenantMapper` XML（`UPDATE tenants ...`）。
- `KnowledgeSpanRepository`：批量 upsert/查询迁 `KnowledgeSpanMapper` XML；`NamedParameterJdbcTemplate` 的 `<foreach>` 改 MyBatis `<foreach>`。
- `HousekeepingService`/`StartupTaskRecovery`/`KnowledgeStartupRecovery`：用 `TenantSystemScope.call(purpose, ...)` 包裹 Repository 调用；SQL 无 tenant 条件；由 RLS `system_only`/`ragagent_system_scope()` 放行。
- `StorageBackendRepository`/`ResourceRepository`：`JdbcClient` -> Mapper XML；`UPDATE tenants` 改 tenant `api`；`DatabaseDialects` 分支删除（只支持 PostgreSQL）。
- `VectorStoreConfigService`：引用计数改 knowledge `api` 的 `VectorStoreReferenceProvider`（或 `KnowledgeReferenceQuery`）。
- `SkillCatalogService`：引用检查改 `SkillRepository` + `CustomAgentMapper` 的 jsonb 查询 XML。
- `AgentToolKbBackends`：grep 直查 `chunks/knowledges` 改 knowledge `api` 的 `KnowledgeGrepPort`；agenttools 只依赖端口。
- `AgentWebPages`：网页引用统计改 websearch/knowledge `api`；不保留 JdbcTemplate。
- `DatabaseQueryTool`/`AgentToolDataBackends` 保留工具白名单：只读账号、`statement_timeout`、RAGENT_TOOL RLS；删除手写租户条件（若仍有）。

**Steps**

- [ ] 写 `TenantLineSystemScopeTest`：普通作用域缺租户上下文 -> 抛错；`TenantSystemScope` 内无 tenant 条件的 SELECT 成功；RLS 以 `app.tenant_id='system'` 放行。
- [ ] 逐文件迁 JdbcTemplate；每迁一个文件跑该域 Repository 测试。
- [ ] `JdbcTemplateWhitelistTest` 收紧到白名单类/包 + 测试；预期 18 -> 0（非白名单）。
- [ ] `mvn -B -pl backend/app -am test -Dtest='com.ragagent.knowledge.*,com.ragagent.storage.*,com.ragagent.auth.*'` + PG IT。
- [ ] 提交 `refactor(data): JdbcTemplate 收敛到 pgvector/工具白名单`。

### Task 11：Repository 收口与 `MemoryTxTemplate` 删除

**Files**

- 12 个直接注入 Mapper 的类（见 2.3）
- Create：`agentmanagement/skill/SkillRepository.java`
- Modify：`memory/repository/MemoryRepository.java`、`MemoryVectorStore.java`、`MemoryIndexStore.java`
- Delete：`memory/repository/MemoryTxTemplate.java`
- Modify：`memory/repository/package-info.java`
- Create：`arch/DirectMapperInjectionTest` 收紧（Task 0 已有）

**要点**

- 12 个类改为注入 Repository；Repository 方法用 Entity/Condition 出入参，不暴露 Mapper。重点：`KnowledgeBaseLookupAdapter` 改 `KnowledgeBaseRepository`；`McpOAuthWiring` 改注入 `McpServiceRepository` 而不是 Mapper。
- `MemoryRepository` 的公开写方法加 `@Transactional`；`MemoryVectorStore`/`MemoryIndexStore` 改用 `TransactionTemplate` 或调用 Repository 的 `@Transactional` 方法；删除 `MemoryTxTemplate` bean 与所有 `tx.withSubject` 调用。
- 单表聚合根：被触碰的 `SkillRepository`/`TenantRepository`/`UserRepository`/`SessionRepository` 等优先 `extends ServiceImpl<Mapper, Entity>`；多表聚合保留组合注入。
- 跨域 Adapter 只调用 `api`/Repository，不直接查对方表。
- 更新 `docs/architecture/port-map.md`（新增 grep/config/reference 端口）。

**Steps**

- [ ] 先加 `DirectMapperInjectionTest` 的失败断言（12 个类）。
- [ ] 逐个改 12 个类；每改一个跑该类测试。
- [ ] 删除 `MemoryTxTemplate`；跑 memory 全部测试 + PG IT。
- [ ] 收口 `DirectMapperInjectionTest` 到 0；`mvn -B -pl backend/app -am test-compile`。
- [ ] 提交 `refactor(repository): Mapper 访问入口收口并删除 MemoryTxTemplate`。

### Task 12：租户条件清零与 `TenantFilterGuard` 退役

**Files**

- Modify：`backend/app/src/test/java/com/ragagent/persistence/PostgresTenantIsolationIT.java`（删除 off+guard 遗留断言，保留 auto + RLS）
- Modify：`backend/app/src/test/java/com/ragagent/persistence/PostgresTenantLineAutoIT.java`（扩面）
- Modify：`scripts/tenant-sql-exceptions.json`（只留 B/D/系统）
- Modify：`TenantFilterGuard.java`（删 `ALLOWED_STATEMENTS`，或整体删除）
- Modify：`MybatisPlusConfig.java`（移除 Guard 注册）
- Delete：`TenantFilterGuardWhitelistTest.java`
- Modify：`scripts/check-tenant-table-classification.py`（去掉 `TenantFilterGuard.TENANT_TABLES` 依赖，保留 migrations ↔ 分类 JSON 对账）
- Modify：`run-guards.sh`（删除相关条目，如适用）

**要点**

- `PostgresTenantLineAutoIT` 是迁移期与最终的主隔离用例（auto + RLS）；`PostgresTenantIsolationIT` 在 Task 1 已切 auto，Task 12 删除其中“off+guard 才能过”的遗留断言，不得留下测试假象。
- 保留 `PostgresTenantLineAutoIT` 对共享目录/B 类/D 类的覆盖。
- `tenant-sql-exceptions.json` 最终只允许：
  - `SharedCatalogStatements` 8 条 B 类；
  - D 类系统通道（`users/auth_tokens/passports/system_settings/tenants`）；
  - 系统维护/启动恢复语句；
  - 不含任何 A/C 业务查询。
- 删除 `TenantFilterGuard` 前必须满足：A/C SQL 零 `tenant_id`；所有域 PG IT 绿；RLS 隔离矩阵绿；`PostgresTenantLineAutoIT` 覆盖 INSERT/UPDATE/DELETE。
- 保留 `SoftDeleteFilterGuard`/`FullTableWriteGuard`；它们不依赖手写租户条件。

**Steps**

- [ ] 以 `PostgresTenantLineAutoIT` 为主用例跑全量隔离；删除 `PostgresTenantIsolationIT` 的 off+guard 遗留断言；预期先红（部分 SQL 仍手写条件/插件未覆盖），逐域修。
- [ ] 用 `tenant-sql-exceptions.json` 收紧清单；每删一条跑对应域 IT。
- [ ] 删除 `TenantFilterGuard` 与配置注册；同步 `check-tenant-table-classification.py` 去掉对其 `TENANT_TABLES` 的三方对账（保留 migrations ↔ 分类 JSON）；`mvn -B clean verify` + PG IT。
- [ ] 提交 `refactor(tenant): 删除手写租户条件与 TenantFilterGuard`。

### Task 13：收尾、守卫替换、全量验证

**Files**

- Delete：`scripts/check-mapper-annotations.py`（被 `MapperSqlAnnotationsTest` 取代）
- Modify：`scripts/run-guards.sh`（移除该守卫）
- Modify：`docs/internal/HANDOFF.md`
- Modify：`docs/architecture/packages.md`/`port-map.md`（生成器重跑）
- Modify：`README.md`（数据访问口径，如有）

**Steps**

- [ ] 确认 4 个 ArchUnit 测试全绿；`scripts/check-mapper-annotations.py` 删除后 `run-guards.sh` 绿。
- [ ] `mvn -B process-test-classes`；`mvn -B clean verify`；`RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify`。
- [ ] `python3 scripts/check-schema-parity.py`、`check-tenant-table-classification.py`、`check-tenant-rls-policies.py` 绿。
- [ ] 前端 `npm run type-check && npm test`（Mapper 迁移不应改 API，但 OpenAPI 快照门要过）。
- [ ] 更新 HANDOFF：完成域、剩余仓储、JdbcTemplate 白名单、PG IT 条数、后续事项。
- [ ] 提交 `docs(data): 数据访问治理收尾与守卫替换`。

## 5. 验收清单

1. `backend/app/src/main/java/**/mapper/*.java` 中 `@Select/@Insert/@Update/@Delete` 为 0；`MapperSqlAnnotationsTest` 绿。
2. 所有自定义 SQL 在 `src/main/resources/mapper/**/*.xml`；`MapperXmlContractTest` 解析全部 XML，无重复/孤儿 statement。
3. `JdbcTemplateWhitelistTest` 绿：非白名单包 0 个 JdbcTemplate/JdbcClient；白名单仅 pgvector、`agenttools.sql`、framework persistence、config 装配、测试。
4. `DirectMapperInjectionTest` 绿：Repository/Mapper 之外 0 个 Mapper 依赖。
5. `tenant-sql-exceptions.json` 只含 B/D/系统通道语句；A/C 业务 SQL 无 `tenant_id`。
6. `PostgresTenantIsolationIT` 在 tenant-line auto + RLS 下通过；跨租户读写被拒；系统通道可按 purpose 跨租户。
7. `TenantFilterGuard` 删除；`SoftDeleteFilterGuard`/`FullTableWriteGuard` 保留；`SharedCatalogStatements` 8 条语义不变。
8. `MemoryTxTemplate` 删除；memory 事务边界在 Repository/Service 公开方法上；memory PG IT 绿。
9. `scripts/check-mapper-annotations.py` 删除；`run-guards.sh` 全绿；`mvn -B clean verify` 绿；PG IT 0 失败/0 跳过（环境缺失除外）。
10. 文档：HANDOFF 记录完成域/余量；`docs/architecture/port-map.md` 与新增端口同步；README 数据访问口径更新。

## 6. 风险与回退

| 风险 | 影响 | 缓解 |
|---|---|---|
| XML 重写改变 SQL 语义（排序/软删/租户范围） | 业务结果变化，测试可能未覆盖 | 每域先加表征测试；复杂 SQL（ON CONFLICT/FOR UPDATE/jsonb/分页）必做 PG IT；禁止顺手优化 |
| MyBatis XML 的 jsonb TypeHandler 漏挂 | 写入报 `jsonb vs varchar`，或读回 null | 每个 jsonb 列在 `resultMap` 显式挂 handler；PG 往返测试 |
| 删除手写 `tenant_id` 后 TenantLine 未覆盖某 SQL | 越权/全表读 | 插件 auto + RLS 双保险；`tenant-sql-exceptions.json` 棘轮；每域隔离测试 |
| 系统维护迁 Mapper 后缺租户上下文 | 启动恢复失败 | `TenantLineSqlHandler` 系统作用域跳过 + `TenantSystemScope`；启动 IT |
| B 类共享目录条件被误删 | 平台内置 Agent/模型/技能不可见 | `SharedCatalogStatements` 8 条保持；B 类语句 PG IT |
| `TenantFilterGuard` 删除过早 | 失去运行期兜底 | 最后一步删除；先完成 A/C 清零 + RLS + auto 测试；保留 `FullTableWriteGuard` |
| `JdbcTemplate` 白名单扩大 | 绕过 RLS/审计 | 白名单按包收紧；ArchUnit 守卫；新增例外需评审 |
| Repository 收口改坏事务边界 | 部分写失败/锁失效 | `@Transactional` 只加在公开方法；`MemoryTxTemplate` 删除前跑 memory 全部测试；行锁方法在事务内调用 |
| 与 V1/ID 方案并行冲突 | 同一 Mapper 二次改写/合并冲突 | 同一域顺序：ID 迁移 -> XML 迁移 -> PG IT；两方案共享域顺序 |

**回退**：

- 每个域独立提交；单域失败只回退该域 XML/Repository 改动，不影响其他域。
- `TenantFilterGuard` 删除是最后一步；删除前保留分支 tag，必要时恢复 guard 与白名单。
- `MemoryTxTemplate` 删除前保留提交锚点；事务边界回归时优先恢复模板，不直接改业务 Service。
- 若 TenantLine 在复杂 XML 上出现解析失败，先保留该语句的显式 `tenant_id` 并登记例外，RLS 继续兜底；不要直接关闭 RLS 或改用超级用户。

## 7. 工作量与执行顺序

| 阶段 | 内容 | 估算（1 人） |
|---|---|---:|
| B0 | Task 0~1 守卫/XML 基建/favorite 试点 | 3~4 天 |
| B1 | Task 2~5 小域/auth/session/channel/mcp（129 个方法；含 favorite 试点 4 个共 133） | 8~12 天 |
| B2 | Task 6~9 knowledge/memory（165 个方法） | 10~14 天 |
| B3 | Task 10~12 JdbcTemplate/Repository/租户 Guard | 6~9 天 |
| B4 | Task 13 收尾/全量 | 2~3 天 |
| 合计 | | **约 29~42 人日** |

建议顺序：**Task 0 -> 1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 7 -> 8 -> 9 -> 10 -> 11 -> 12 -> 13**。Task 1 完成后暂停评审，确认 XML 形状与 TypeHandler 约定；Task 5 完成后暂停，确认 B 类共享目录与 MCP upsert；Task 12 是风险最高的一步，必须在所有域 PG IT 绿后执行。

## 8. 与基线方案的域顺序对齐

| 顺序 | 基线方案（ID/DDL） | 数据访问方案（XML/租户） |
|---|---|---|
| 1 | Task 0~6（V1 重建） | — |
| 2 | Task 7 customer 试点 | Task 1 favorite 试点 |
| 3 | Task 8 auth/tenant | Task 2 model/vectorstore/websearch/customer |
| 4 | Task 9 knowledge | Task 3 auth/datasource/agentmanagement |
| 5 | Task 10 session | Task 4 session/channel |
| 6 | Task 11 agent/mcp/channel | Task 5 mcp |
| 7 | Task 12 memory/model/vector | Task 6~9 knowledge/memory |
| 8 | Task 13 JSON/边界 | Task 10 JdbcTemplate |
| 9 | Task 14 TestSchema/全量 | Task 11~13 Repository/Guard/收尾 |

同一域内推荐顺序：**DDL/V1 已就位 -> ID 类型迁移 -> XML 迁移 -> 该域 PG IT**。如果两条线由不同人执行，先完成基线方案全量，再执行本方案；Mapper 注解 SQL 会在第二步被 XML 替换，返工仅为接口签名，不产生行为变化。
