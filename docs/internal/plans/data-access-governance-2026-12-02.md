# 数据访问层治理实施方案 v2（XML / Repository / 跨域属主 / 租户条件 / JDBC 白名单）

- 初版日期：2026-12-02
- v2 修订：2026-12-03
- 状态：**评审通过（2026-12-03，D1/D2/D3 已拍板）；Task 0~14 已完成（Task 14 收尾提交待推送）**
- 对应蓝图：D5、D14、D22、D25、5.5、5.7、5.11、6、7
- 关联方案：《新 V1 基线重建与主键/时间/软删统一实施方案》
- 本方案性质：只规定实施方案；本次修订不修改 Java、SQL、应用配置，也不以文档评审代替项目测试
- v2 修订原因：纠正 v1 的现状失真、跨域任务错配、红色守卫、既有测试漏项、H2 冲突、事务边界偏离与验收盲区

## 0. 给实施 Agent 的执行约束

1. **先过决策门，再写迁移代码**。第 1 节的 H2、软删、工具数据源三项决策必须有明确结论，并同步蓝图或关联方案；不得由实施 Agent 在单个 Mapper 中临时选择。
2. **一次只完成一个域或一个明确基础设施切片**。不得把“全部注解 SQL 删除 + 全部 JDBC 收敛 + 删除 TenantFilterGuard”放在同一个提交。
3. **每个提交保持绿色**。不允许提交预期长期失败的守卫。存量问题用双向棘轮：基线外新增即红，已清理条目未从基线删除也红。
4. **每个域按固定顺序执行**：ID/DDL 就绪 → 跨域属主与端口 → XML/Repository → 租户条件清理 → 类型处理器 → 域内测试与真 PG → 架构守卫 → 必要的 API/UI/检索回归。
5. **不改变业务语义和 HTTP 契约**。除本方案明确批准的“租户条件改由插件注入”和“跨域 SQL 改走属主域 API”外，不顺手修改排序、分页、锁、软删、upsert、返回字段或错误语义。
6. **跨域端口先于 XML**。不得先把其他域的表搬进本域 XML，再把“跨域 API 改造”留到以后。
7. **A/C 类业务 SQL 不保留手写 `tenant_id`**。B 类共享目录、D 类全局表、系统通道和 retrieval-engine 索引谓词必须按实际语句登记；不得凭表名猜测例外。
8. **不新增 A/C 租户例外**。TenantLine 或 JSqlParser 无法处理某条 SQL 时，该域不得验收；可以先回退本域，不得通过新增永久例外或关闭 RLS 假装完成。
9. **不允许把 JdbcTemplate 换成 JdbcClient 就算治理完成**。只有第 4.4 节的精确白名单可以保留，包级白名单不得扩大到整个 `config..` 或 `framework.persistence..`。
10. **事务只在 Service 公开用例方法上**。Repository 提供锁与原子 SQL，不把 `@Transactional` 移到 Repository 来规避 Service 自调用；事务内不得调用 LLM、Embedding、向量库、渠道或其他外部系统。
11. **与 V1/ID 方案同域串行**：先完成 ID 类型迁移，再改 XML；禁止同一 Mapper 同时承担 ID 变更、注解删除和业务改写。
12. 本专项不升级 Spring Boot/MyBatis-Plus，不引入 JobRunr、Sa-Token 或 Spring Modulith；这些属于其他蓝图工作流，不代表本专项可以替代它们的验收。

## 1. 评审决策门

以下三项是执行前置条件。表中“建议结论”用于评审，不等于已经获批。

| 决策 | 建议结论 | 必须同步的内容 |
|---|---|---|
| D1：H2 与方言分支 | **按蓝图逐步以 Testcontainers PostgreSQL 替代受影响 H2 Mapper/Repository 测试，再删除方言分支** | 修改基线方案继续保留 H2 `TestSchema` 的冲突安排；列出测试迁移清单与工作量。若评审决定暂留 H2，则本方案删除 H2 分支的任务全部撤回 |
| D2：软删机制 | **沿用基线方案 S4：显式 `deleted_at` + Repository 过滤 + SoftDeleteFilterGuard，不启用 `@TableLogic`** | 作为对蓝图 5.11 第 4 条的正式 ADR 偏离回写蓝图；所有软删表语句必须有显式过滤或登记的系统读已删语义，不能依赖 fail-open Guard 证明正确 |
| D3：受控 SQL 工具数据源 | **生产环境专用 `ragagent_tool` 只读账号缺失时 fail-closed，不回退主 DataSource** | 修改 `TenantDataSourceWiring`、`AgentToolDataBackends` 与部署配置；本地回退如需保留，必须显式 opt-in，且不得作为生产验收路径 |

另有两项不需要重新选择，但必须写入评审记录：

- 事务位置严格按蓝图放在 Service，不采用 v1 的 Repository 事务方案。
- 本专项只完成数据访问治理，不单独宣称蓝图 7 的全部标准已经完成。

### 1.1 评审结论（2026-12-03）

| 决策 | 结论 | 落地 |
|---|---|---|
| D1 | **按域渐进迁 PG**：只把被迁移 SQL 直接覆盖的 H2 Mapper/Repository 测试改 Testcontainers PostgreSQL，其余保留 H2；方言分支随域删除 | 任务：`scripts/baselines/pg-test-migration.json`（70 个候选文件，默认 pending-review，逐 Task 核定）；基线方案保留 `TestSchema`，Task 14 的 H2 行为说明改为“非迁移域仍用 H2” |
| D2 | **沿用显式 `deleted_at` + Repository 过滤 + `SoftDeleteFilterGuard`，不启用 `@TableLogic`** | 已在蓝图 5.11 第 4 条登记 ADR 偏离；与基线方案 S4 一致 |
| D3 | **生产 fail-closed**：缺 `ragagent_tool` 只读账号时工具查询直接失败，不回退主 DataSource；本地回退必须显式 opt-in，不作为生产验收路径 | Task 11 修改 `AgentToolDataBackends`/`TenantDataSourceWiring` 与部署配置 |

### 1.2 Task 0 机器盘点结论（2026-12-03）

- **注解 SQL 实际 299 个方法**。朴素 grep 得 298，漏的是 `UserMapper#insertTenantless` 的全限定写法
  `@org.apache.ibatis.annotations.Insert`；新守卫必须用反射判定（`MapperSqlAnnotationsTest` 已按此实现，
  并在测试里钉了全限定探针）。
- 37 个 Mapper 文件：memory 85 / knowledge 80（wiki 53 + 其余 27）/ mcp 26 / channel 24 / session 22 /
  auth 14 / datasource 12 / agentmanagement 10 / customer 8 / vectorstore 6 / websearch 6 / favorite 4 / model 2。
- 形态：`<script>` 64 条、`typeHandler=` 90 处、`ON CONFLICT` 37 条、`FOR UPDATE/SKIP LOCKED` 11 条、
  `Map<String,Object>` 返回 6 个方法（全在 Task 2 要删除的 `ModelUsageMapper` 与 `AgentQuestionMapper`）。
- `SharedCatalogStatements` 确认 10 条（Model 3 / Skill 3 / MCP 4）；Model/Skill 是 BaseMapper 内部语句，
  没有注解 SQL，MCP 4 条进入租户例外批准清单。
- 跨域 SQL 实测比 v2 清单多两处：`ImChannelMapper#listByTenantWithAgent`（channel → agentmanagement.custom_agents）
  与 `SessionMapper#selectImPlatform/countPaged/queryPaged`（session → channel.im_channel_sessions）；
  已登记为 legacy，Task 5 内解决（走属主域 api）。
- **`check-insert-id.py` 原只扫 `.java`**：注解 SQL 迁 XML 后 R1 主键守卫会静默失明。已扩面到
  `resources/mapper/**/*.xml`（含 `<include>` 展开）；用“缺 id 的 chunks INSERT”探针验证会红。
- **ServiceImpl 精确清单**：本专项确认可继承 `ServiceImpl` 的单表聚合根 5 个——
  `CustomAgentRepository`、`VectorStoreRepository`、`WebSearchProviderRepository`、
  `ChannelSessionRepository`、`McpToolApprovalRepository`：均单一实体表，整行 INSERT 可等价换成
  `save`，无复合主键/upsert/行锁/跨表原子写。其余保持 Repository 组合 Mapper：复合主键
  （`UserResourceFavoriteRepository`）、partial update/软删/upsert/锁（TenantAPIKey、McpMetadata、
  TaskPendingOps 等）、多表或跨域（Session、Message、WikiPage、Memory、McpOAuth、ImChannel 等）。
  Task 12 按此清单改造，不机械全量转换。

### 1.3 Task 1 试点记录（2026-12-03，待评审）

- `mapper-locations: classpath*:/mapper/**/*.xml` 写入主/测试两份 `application.yml`（测试 classpath 覆盖主配置的坑已用守卫钉住）。
- favorite 四条语句迁 `resources/mapper/favorite/UserResourceFavoriteMapper.xml`：显式列、自动映射、
  显式参数名（`-parameters` 已开）；R-2 299→295，覆盖清单 4 条改 `source=xml`。
- `MapperXmlContractTest`：真实 `XMLMapperBuilder` 解析、namespace/方法存在性、坏 XML 探针、两份配置检查。
- H2 证据：`FavoriteXmlTenantLineTest`（`tenant-line=auto`：跨租户 find/list/delete 为空/0 行，缺上下文
  `MyBatisSystemException` 根因 `MybatisPlusException`）；契约金片 `FavoriteContractTest` 5/5 绿。
- 真 PG：`PostgresTenantLineAutoIT#favoriteXmlCrudUnderAuto`（auto + RLS；5/5 绿）。
- **TypeHandler 尚未在试点验证**：favorite 无 jsonb。Task 3 首个 jsonb 语句迁移前必须先补
  “resultMap 读 + `#{...typeHandler}` 写”的往返测试；届时评审本节的映射策略。
- 覆盖矩阵形状：`scripts/baselines/data-access-statement-coverage.json` 的 `source` 是唯一迁移刻度，
  `tests`/`pgEvidence` 随任务填；Task 3 起每域追加，不另起台账。

### 1.4 Task 2 跨域属主前置记录（2026-12-03，待提交）

- **Model**：`model.api.ModelReferenceProvider`（Kind=KNOWLEDGE_BASE/AGENT，Reference=id/name/bindings）
  由 knowledge 与 agentmanagement 各自实现并按 {@code name,id} 排序、只返回非空绑定；
  `ModelService` 只做聚合与 50 条截断。`ModelUsageMapper`/`ModelUsageRepository` 删除，
  2 条跨域 SQL 消失；新增聚合/provider 单测 4 条。
- **AgentQuestion**：`knowledge.api.kb.SuggestedQuestionQueryPort` 承接 4 条语句（FAQ/文档候选、
  标签身份、标签展开 knowledge），SQL 逐字迁移到 `ChunkMapper`/`KnowledgeTagMapper`；
  `findKbs` 改走 `KnowledgeBaseRepository.findByIds`（`KnowledgeBaseMapper.selectList` 已在
  TenantFilterGuard 系统通道登记）。`AgentQuestionMapper`/`AgentQuestionRepository` 删除；
  agentmanagement 的 `SuggestionScopeResolver`/`AgentSuggestedQuestions` 只依赖端口。
- **VectorStoreService**：新增 `retrieval.spi.KnowledgeBaseTenantResolver`，knowledge 实现
  `KnowledgeBaseTenantResolverAdapter`（`findByIdAny`，不过滤软删，等价旧裸 JDBC）；engine 的
  `knowledge_bases` 查询删除，`requireTenantForKnowledgeBases` 改走 SPI，保留“同批同租户 /
  缺失 fail-closed”。`EngineAssemblyConfig` 显式注入端口。
- **守卫/清单**：R-2 295→292；覆盖清单 296 条（移除 7 条跨域、新增 4 条 knowledge 语句，
  `removedStatements` 登记去向）；表属主跨域基线 23→**14**；租户基线同步。
- **验证**：`mvn -B clean verify` 绿；真 PG `PostgresTenantLineAutoIT` **6/6**（新增
  `vectorStoreResolvesTenantThroughSpi`：SPI 解析、embeddings 写入、RLS 跨租户不可见、系统通道下
  同批跨租户拒绝）与 `PostgresTenantIsolationIT` **20/20**。

### 1.5 Task 3 小域记录（2026-12-03，待提交）

- **XML**：`vectorstore/VectorStoreMapper.xml`（6 条）、`websearch/WebSearchProviderMapper.xml`（6 条）、
  `customer/CustomerMapper.xml`（7 条）、`customer/PassportMapper.xml`（1 条）。显式列 + `<sql>/<include>`；
  jsonb 两向分别由 resultMap 与 `#{...,typeHandler=}` 承担；金额/H2 不涉及。
- **租户条件**：customer 7 条删除手写 `tenant_id`（TenantLine 注入 + RLS）；方法参数暂保留供审计，
  SQL 不消费。vectorstore/websearch 的租户谓词留到 Task 13 统一收口（本轮保持行为不变）。
- **引用端口**：新增 `vectorstore.api.VectorStoreReferenceProvider`，knowledge 实现
  `VectorStoreReferenceAdapter`（`KnowledgeBaseRepository.countByVectorStoreId`）；vectorstore 删除
  `knowledge_bases` JDBC 与自身 `JdbcTemplate` 依赖（构造 7 参，A7/JdbcTemplate 白名单同步摘除）。
- **验证**：H2 `VectorStoreXmlJsonbTest`/`WebSearchXmlJsonbTest`（jsonb 往返）、
  `CustomerXmlTenantLineTest`（显式 B + 上下文 A 仍返回 A）、契约测试 4/4 + 7/7；真 PG
  `PostgresTenantLineAutoIT#vectorStoreXmlJsonbRoundTripOnPostgres` **7/7**；R-2 292→**272**，
  跨域基线 14→**13**；`mvn -B clean verify` 绿。

### 1.6 Task 4 auth/datasource/agentmanagement 记录（2026-12-03，待提交）

- **XML**：`auth/TenantAPIKeyMapper.xml`（12，jsonb 读 resultMap + 写 RawJsonb handler）、
  `auth/TenantMapper.xml`（2）、`auth/UserMapper.xml`（1，全限定注解迁入）、
  `datasource/DataSourceMapper.xml`（5，3 个 jsonb 列）、`datasource/SyncLogMapper.xml`（7，
  result jsonb）、`agentmanagement/CustomAgentMapper.xml`（5，config 读 CAST + 写 RawJsonb）。
- **配额适配器**：`TenantStorageQuotaAdapter` 改依赖 `TenantRepository`；新增
  `TenantMapper.adjustStorageUsed`（GREATEST，XML）替代 JdbcTemplate 拼接；A7/直注基线摘除。
- **租户谓词裁决（对方案文字的偏离，已按实际通道登记）**：`TenantAPIKeyMapper` 的
  `listByTenant/selectByIdForTenant/updateForTenant/revokeForTenant` **保留显式 tenant_id**——
  系统管理员跨租户管理通道（`@IgnoreTenant` + 路径租户）不能只靠当前上下文；登记为
  `system-maintenance` 批准例外。平台 Key 的 `tenant_id=NULL` 仍只在 insert 路径。
  CustomAgent 5 条保留本租户 CRUD 谓词（方案只要求不新增共享目录 OR 条件）。
- **验证**：R-2 272→**241**；覆盖清单 297；XML 契约/语句/表属主/租户守卫全绿；
  API Key（Repository 9 / Service 26 / Controller 22）、DataSource（Repository 25 / Service 50 /
  Http 38）、Agent 契约 3、System 契约 19、FullTableWriteGuard 9 全绿；`mvn -B clean verify` 绿。
  RLS 由既有 `TenantRlsPolicyPostgresTest`（tenant_api_keys 双 Key）覆盖。

### 1.7 Task 5 session/channel 记录（2026-12-03，待提交）

- **channel 切片**（已提交 `c757bd272`）：ImChannel 10 / Embed 8 / ChannelSession 6 迁 XML；
  jsonb 两向（credentials / allowed_origins / metadata）。`ImChannelMapper#listByTenantWithAgent`
  的 `LEFT JOIN custom_agents` 改为本表 `listByTenant` + `AgentLookup.hasAgentRow/view`
  过滤与补名，跨域基线 13→**12**。
- **session 切片**：Session 12 / Message 7 / MessageSuggestion 3 迁 XML；Message 9 个 jsonb
  列与 `is_completed/is_fallback` 显式 resultMap；`ON CONFLICT`/`NOT EXISTS` 双方言保持。
- **跨域例外（已拍板）**：`SessionMapper#selectImPlatform/countPaged/queryPaged` 继续读
  `im_channel_sessions`。列表的 `src/agent` 过滤与 IM 展示依赖 `LEFT JOIN`；去 join 需
  sessions 冗余列或专用读模型，会改分页语义。登记为跨域 legacy（去向：基线 schema
  冗余列或 Task 14 复核），不在本任务改查询形状。
- **验证**：R-2 241→**195**；覆盖清单 297；SessionHttp 44、MessageHttp 23、
  MessageRepository 21、SessionQueryPaged 16、SuggestionRepository 13、Attachment 11、
  Embed 8、ImContract 1 全绿；`mvn -B clean verify` 绿。

### 1.8 Task 6 mcp 记录（2026-12-03，待提交）

- **XML**：`mcp/McpMetadataMapper.xml`（7）、`McpServiceMapper.xml`（6）、
  `McpToolApprovalMapper.xml`（5）、`McpOAuthTokenMapper.xml`（5）、
  `McpOAuthClientMapper.xml`（3）；显式列 + resultMap。
- **语义保留**：共享目录 `(tenant_id = ? OR is_builtin)` 括号原样；`updatePartial`
  只写 patch 中出现过的列；metadata `synced_at <= ?` 版本护栏；OAuth refresh 租约 CAS
  仍以受影响行数判定；5 个 jsonb（tools/headers/auth_config/advanced_config/stdio_config/
  env_vars）与加密 token/client_secret 两向 TypeHandler。
- **验证**：R-2 195→**169**；覆盖清单 297；116 项 MCP 相关测试与守卫全绿
  （MetadataRepository 2 / OAuthRepository 4 / ServiceService 27 / HttpContract 23 /
  Contract 4 / OAuthController 22 等）；`mvn -B clean verify` 绿。

### 1.9 Task 7 wiki 记录（2026-12-04，待提交）

- 5 个 Mapper 53 条迁 `mapper/knowledge/wiki/*.xml`（Page 31 / Folder 8 / Revision 7 /
  TaskPendingOp 4 / PageIssue 3）；jsonb 两向、`ON CONFLICT` / H2 `MERGE` 分支、
  `categoryRankOrder` / `listColumns` 片段原样；`prune*` 的 `@Update` 声明按 DELETE 语义
  落 `<delete>`（SQL 未变）。
- 验证：WikiHttpContract 66、Ingest/Graph 等 wiki 域测试全绿；XML 契约解析通过。

### 1.10 Task 8 knowledge/Span/grep 记录（2026-12-04，待提交）

- `ChunkMapper` 6 + `KnowledgeTagMapper` 25 迁 `mapper/knowledge/*.xml`；动态 OR 候选与
  `CASE` 批量更新逐字保留。
- `KnowledgeSpanRepository` 的 JdbcTemplate 语句迁 `KnowledgeSpanMapper.xml`：
  PG `ON CONFLICT` 只对非 NULL 内容列 DO UPDATE；H2 count→update/insert；jsonb 三列
  TypeHandler；cancel BFS/统计/租户兜底全部保持。Repository 只保留方言探测。
- grep 工具的 chunks/knowledges/tag 关系直查收回 `knowledge.api.chunk.GrepChunkQueryPort`
  （PG `~*` / 通用 `REGEXP` / H2 `REGEXP_LIKE` 三档；范围 OR、500 上限、count 回填、
  fetchTags 全保留）；`AgentToolKbBackends` 去 JdbcTemplate，A7/直注明细同步摘除。
- 验证：Chunk/ChunkEdit/Span/grep 工具等测试全绿；架构守卫全绿。

### 1.11 Task 9/10 memory 记录（2026-12-04，待提交）

- 7 个 Mapper 85 条迁 `mapper/memory/*.xml`；括号优先级、排序破平局、COALESCE、scope
  子查询、`FOR UPDATE`、upsert 双方言、halfvec `::halfvec`/`<=>`、bytea
  `ByteArrayTypeHandler` 全保留。`MemoryExtractionSessionMapper` 删除仅供注解的
  `COLUMNS` 常量。
- **注解 SQL 299→0**；R-2 基线 0；覆盖清单 314（含 span/grep 新 XML 语句）。
- 验证：memory/wiki/chunk 相关 1221 项域测试与全量守卫通过；`mvn -B clean verify` 绿。

### 1.12 Task 11 第一批记录（维护/技能/工具库，2026-12-04，待提交）

- `HousekeepingService` / `KnowledgeStartupRecovery` / `StartupTaskRecovery` 的
  JdbcTemplate 语句迁 `KnowledgeMaintenanceMapper.xml`（10 条）与 `SyncLogRepository`
  新增方法；`HousekeepingService`/`KnowledgeStartupRecovery` 经
  `KnowledgeMaintenanceRepository` 依赖持久层（A16 service→mapper 不越界）；入口
  `@IgnoreTenant`/system 作用域保持；恢复 SELECT 补 `deleted_at IS NULL` 以过软删守卫。
- `SkillCatalogService` 引用检查（custom_agents）迁 `CustomAgentMapper.xml`；
  B 类共享目录读登记批准例外。
- D3：`AgentToolDataBackends` 无 `ragagent_tool` 且未显式
  `ragagent.tools.db.allow-main-fallback=true` 时 fail-closed；新增负向探针测试；
  测试 yml 显式 opt-in。
- A7/直注/JDBC 租户基线同步收紧；覆盖清单 327；全量 `mvn -B clean verify` 绿。
- **余量**：storage 的 tenants/knowledge 跨域端口、ResourceRepository/
  StorageBackendRepository/AgentWebPages 的 JDBC 收敛；Task 12~14。

### 1.13 Task 11 余量/12/13/14 记录（2026-12-04，待提交）

- **Task 11 余量**：storage 两仓储 JDBC 迁 XML；`TenantStorageBackendPort`（auth 实现）与
  `StorageReferenceProvider`（knowledge 实现）落地，storage 跨域直查清零；AgentWebPages 改
  SessionRepository + ResourceCatalogPort#hasBinding；跨域基线 8→3。
- **Task 12**：直注 Mapper 基线清零（新增 SkillRepository 等）；删除 `MemoryTxTemplate`，
  `MemorySubjectLock` 提供带锁原子 SQL，`MemoryLockedOperations` 以 Service 公开方法承载事务；
  新增回滚/锁持有/并发租约/提交可见测试。
- **Task 13**：164 个 XML 语句/片段删除租户谓词与 SET 赋值，`legacyStatements` 199→0；
  `TenantFilterGuard` 与其两份测试删除，插件链缩为「(TenantLine auto) → 分页 → 全表防护 →
  软删探测」；PG 矩阵改 auto+RLS（IsolationIT 20/20、AutoIT 8/8），新增 storage XML 跨租户
  CRUD 证据。**保留项**：`wrapperFiles`（Repository Wrapper 条件计数）与 engine JDBC 租户
  谓词仍按基线记账，未在 Task 13 清零（本专项 Task 13 范围按 legacyStatements 定义）。
- **Task 14**：删除 `check-mapper-annotations.py`（守卫 61 条）；全量验收
  `mvn -B clean verify` 4719/0/0/1、`RAGAGENT_PG_IT=true mvn -Pit` 40/0、前端 858/858、
  schema/RLS/租户分类守卫全绿；文档回写。

## 2. 目标与非目标

### 2.1 目标

1. **注解 SQL 清零**：所有后端主码不再使用 `@Select`、`@Insert`、`@Update`、`@Delete`；自定义 SQL 全部进入 `backend/app/src/main/resources/mapper/<domain>/**/*.xml`。
2. **Repository 收口**：MyBatis Mapper 只被所属域 Repository/Mapper 基础设施引用；Controller、Service、Adapter、Wiring 不直接注入 Mapper。
3. **跨域表属主清零**：跨域读取走属主域 `api`，每张表只有一个写属主；XML、注解、Wrapper、JdbcTemplate/JdbcClient 均纳入检查，不能只守 Java import。
4. **数据访问类型明确**：Mapper/Repository 出入参使用 Entity、Condition 或专用投影，不返回 `Map<String, Object>`。
5. **租户条件清零**：A/C 类业务 SQL 不手写 `tenant_id`，由 TenantLine 自动注入并由 RLS 兜底；例外清单来自实际 SQL 和表分类，不从旧 Guard 白名单反向猜测。
6. **JDBC 精确白名单**：只保留 pgvector、受控 SQL 工具和必要装配/基础设施；白名单按类与职责约束，不允许在白名单类中新增无关业务 SQL。
7. **事务符合蓝图**：删除 `MemoryTxTemplate`，锁与多表写入由 Service 事务包围，Repository 不自建事务模板。
8. **守卫始终可执行**：新增 Java 守卫并复用现有 R-1/R-2、A7、MapperGuardReferenceTest；迁移期间所有提交绿色，最终删除 `scripts/check-mapper-annotations.py`。
9. **行为证据完整**：每个语句有测试覆盖登记；复杂 SQL、动态分支、jsonb、halfvec、锁、upsert、分页、系统通道和跨租户 CRUD 在真实 PostgreSQL 验证。

### 2.2 非目标

- 不机械把全部 Repository 改成 `ServiceImpl`。Task 0 必须列出本专项触碰且确属单表聚合根的精确清单，不能用“优先”作为不可验收的措辞。
- 不在本专项修改 RLS 策略、表结构或 ID 类型；这些由基线方案负责，但两方案必须同域串行。
- 不把 Elasticsearch/Milvus 查询改成 MyBatis；其隔离仍由知识库归属校验负责。
- 不重写与数据访问无关的测试；但 D1 决定移除 H2 后，受影响的持久化测试必须迁入真实 PG，不属于“无关测试”。
- 不追求本专项删除全部 `scripts/check-*.py`；蓝图其余守卫清理由对应工作流负责。
- 不在本专项完成全部 UI/API/检索安全网建设，但复用蓝图要求的既有安全网；涉及域必须执行相应回归。

## 3. 修订后的已核实现状

> 数量基线仍以 Task 0 的机器盘点为唯一准绳。v1 的“298 个方法”与现有 R-2 的 299 基线不一致，必须在开工前解释并统一，不能继续手工沿用。

### 3.1 不能再按 v1 执行的特殊映射

| 对象 | 当前实际职责/问题 | v2 处置 |
|---|---|---|
| `SharedCatalogStatements` | 当前为 **10 条**：Model 3、Skill 3、MCP 4；Model/Skill 各含 `selectWithCursor` | 以实际 10 条为起点逐条审查；不得按 v1 写成 8 条 |
| `ModelUsageMapper` | model 域直查 `knowledge_bases`、`custom_agents`，返回 `Map<String,Object>` | **不迁 XML**；删除 Mapper，改 `ModelReferenceProvider`，由 knowledge、agentmanagement 分别实现并返回专用投影 |
| `AgentQuestionMapper` | agentmanagement 直查 `chunks/knowledge_bases/knowledge_tags/knowledges`，含动态范围和 `Map` 返回 | **不迁 XML**；删除 Mapper，候选查询和 ID 过滤迁 knowledge `api` |
| `CustomAgentMapper` | 当前 5 个自定义方法是本租户 CRUD，没有 v1 所述的内置目录 OR 条件 | 等价迁 XML；不得新增 `is_builtin`/`tenant_id IS NULL` 语义。共享读另行按真实调用登记 |
| `VectorStoreService` | 写入/更新/删除 `embeddings`，并直查 `knowledge_bases` 推导租户；不是读取 `vector_stores` 配置 | 向量 JDBC 保留精确白名单；知识库归属解析移 app/SPI，删除 engine 对业务表的直查；不创建无关的 `VectorStoreConfigPort` |
| `TenantLineInterceptor` | 已在 `beforeQuery` 与 `beforePrepare` 对 system scope 跳过读写改写，并有单元测试 | 直接复用；只补真实 PG 的 Repository/启动恢复链路证据，不重复添加无效果的 `ignoreTable` 分支 |
| `AgentToolDataBackends` | 专用 `ragagentToolJdbc` 缺失时回退主 `JdbcTemplate` | 按 D3 改生产 fail-closed，补角色、RLS、只读和超时测试 |
| `MemoryItemEmbeddingMapper` | 同时含 bytea 向量与 halfvec `<=>` 排名；当前数据库排名路径缺少真实 PG 覆盖 | XML 可继续使用文本 cast/专用 TypeHandler；不得临时扩大 JDBC 白名单，必须新增 halfvec 真 PG 用例 |
| `MemoryItemStore` | 与 `MemoryVectorStore`、`MemoryIndexStore` 一样大量调用 `tx.withSubject` | 纳入 Memory 事务改造的显式文件清单 |

### 3.2 必须与迁移同步处理的现有守卫

| 现有测试/机制 | 迁移影响 | 处理要求 |
|---|---|---|
| `PackageRestructureBoundaryTest` R-2 | 精确断言注解 SQL 基线，清理后必须下降 | 每域同步下调；最终改成零基线或由新零注解守卫替代 |
| `ArchitectureRulesTest` A7 | JDBC 基线是双向棘轮，清理旧类后旧条目会过期 | 每迁一个文件同步删除对应基线条目，最终保留精确白名单 |
| `PackageRestructureBoundaryTest` R-1 | 已守跨域 Java 包依赖，但看不到 SQL 表访问 | 保留并复用；新增语句级表属主守卫，不重复造一条同义规则 |
| `MapperGuardReferenceTest` | 固定读取 `TenantFilterGuard.java` | 删除 Guard 前同步移除该来源，保留其他 Guard 的真实性校验 |
| `TenantFilterGuardTest` | 直接引用 Guard 类型与装配参数 | Task 13 同步删除或改写 |
| `FullTableWriteGuardTest` | 断言包含 TenantFilterGuard 的拦截器数量和顺序 | Task 13 同步更新为保留插件的目标链 |
| `TenantFilterGuardWhitelistTest` | 只服务旧 Guard | Task 13 删除 |
| `SystemChannelRegistryTest` | 当前主要覆盖 `@IgnoreTenant`，显式 `TenantSystemScope.call/run` 需要额外证据 | 扩展系统通道登记或增加等价静态清单，保证显式调用也可审计 |

### 3.3 当前租户与系统通道口径

- A 类普通租户表：TenantLine 注入 SELECT/INSERT/UPDATE/DELETE，RLS 兜底。
- B 类共享目录表：`skills/models/mcp_services/custom_agents`；只有经过 SQL 审查并登记的语句可跳过等值注入。当前清单是 10 条，不凭表分类推导新的共享读。
- C 类租户主体表：`tenants`；不写 `tenant_id`，按 `id` 与 RLS 隔离。
- D 类全局表：`users/auth_tokens/passports/system_settings`；只走受控系统通道。
- 系统维护/启动恢复：复用 `TenantSystemScope` 与现有 TenantLine system skip；普通作用域仍必须注入。
- retrieval-engine：服务于索引命中和向量写入的 `tenant_id/knowledge_base_id` 谓词可以保留，但 engine 不得再直查 `knowledge_bases` 等业务属主表。

## 4. 目标结构与规则

### 4.1 XML Mapper

- 路径：`backend/app/src/main/resources/mapper/<domain>/**/*.xml`；`namespace` 为 Mapper 全限定名。
- `mapper-locations: classpath*:/mapper/**/*.xml`；statement 以全限定 ID 判重，不能误判不同 namespace 下的同名方法。
- 不使用 `SELECT *`；实体使用显式 `resultMap`，聚合/统计使用专用投影。
- jsonb/vector/halfvec 同时处理两个方向：
  - 读取：`resultMap` 的 `<result>` 显式挂 TypeHandler；
  - 写入：INSERT/UPDATE/upsert 的 `#{...}` 显式挂 `typeHandler`，必要时加 `jdbcType=OTHER` 或服务端 cast。
- `@TableName(autoResultMap = true)` 只帮助 BaseMapper，不替代自定义 XML 的读写映射。
- 动态 SQL 使用 `<if>/<foreach>/<choose>/<trim>`；空集合、全 false 分支、NULL 和排序破平局必须有表征测试。
- XML 中的 `<=>`、`<=`、`<>`、`&` 等按 XML 规则转义；迁后必须比较实际 `BoundSql`，不能只验证 XML 能解析。
- 方法名表达业务含义；不返回 `Map<String,Object>`，不使用 `${}` 拼接租户或排序输入。

### 4.2 Repository 与跨域 API

1. Mapper 的判定使用 `@Mapper` 或继承 `BaseMapper`，不得用 `*Mapper` 简单名称匹配，以免误伤 Jackson `ObjectMapper`。
2. 简单 Wrapper 查询只出现在所属域 Repository；Wrapper 中的字符串 `tenant_id` 和 Lambda `getTenantId` 条件同样纳入租户清零。
3. 每张表有唯一写属主；跨域只读走属主域 `api`，跨域写通过属主用例，不在其他域 SQL 中更新该表。
4. `ModelReferenceProvider` 由 knowledge 与 agentmanagement 分别提供引用结果；`VectorStoreReferenceProvider`、`StorageReferenceProvider` 由 knowledge 提供知识库绑定结果。
5. Agent 推荐问题所需 chunk/KB/tag 查询由 knowledge `api` 提供专用 Condition/Projection；agentmanagement 不再持有 knowledge 表 Mapper。
6. `VectorStoreService` 的向量读写留在 engine；知识库租户解析通过 retrieval `spi` 的窄端口或由 app 在写命令中显式提供。KB ID 在 engine SPI 边界继续使用 String，进入 JDBC 前再由 `IdCodec` 解析；不得在 SPI 新增 `config(long id)` 这类不匹配职责的接口。
7. 白名单类中的 SQL 也受表属主约束：pgvector 类只能访问登记的向量/索引表及系统元数据，不得借白名单读取其他业务表。

### 4.3 事务与软删

- Service 公开方法定义事务边界；Repository 提供 `lockXxx`、upsert、批量写等原子操作。
- 需要“锁主体行 → 多次读写 → 提交”的 Memory 用例上移事务到对应 Service；`MemoryItemStore`、`MemoryVectorStore`、`MemoryIndexStore` 只保留持久化协作，不持有事务模板。
- 事务测试必须证明：异常时所有表回滚、锁直到事务结束才释放、并发租约只有一个获胜者、提交后动作不在回滚路径执行。
- 软删按 D2 的批准结论执行。若采用显式过滤，系统通道读已删行必须逐语句登记；SoftDeleteFilterGuard 不能替代语义测试。

### 4.4 JDBC 精确白名单

| 类/范围 | 允许职责 | 明确禁止 |
|---|---|---|
| `com.ragagent.retrieval.engine.pgvector..` | pgvector 检索、写入、重建和索引维护 | 查询 knowledge 等业务属主表获取业务归属 |
| `com.ragagent.retrieval.engine.VectorStoreService` | `embeddings` 向量写入、更新、删除 | `knowledge_bases` 等直查；归属解析必须移出 |
| `DatabaseQueryTool`、`AgentToolDataBackends` | 受控只读 SQL 执行 | 未授权写、无超时、生产回退主账号、系统通道放大 |
| `TenantDataSourceWiring`、`EngineAssemblyConfig` | 数据源与引擎装配 | 直接执行业务 SQL |
| framework persistence 中经清单列出的基础设施类 | 方言、连接绑定、守卫等框架职责 | 整个包无限豁免或新增业务 DAO |
| 测试代码 | 测试播种、验证与容器基础设施 | 以测试白名单反推主码例外 |

ArchUnit 按精确类/包与依赖类型检查；`SqlTableOwnershipTest` 再检查白名单类的 SQL 内容，防止“类合法、SQL 越权”。

## 5. 守卫与测试设计

### 5.1 新增或收紧的 Java 守卫

1. **MapperSqlAnnotationsTest**：扫描全部后端主码，而非只扫 `..mapper..`；初始使用现有存量基线，最终为零。
2. **DirectMapperInjectionTest**：按真实 MyBatis Mapper 判定；只允许所属域 Repository/Mapper 基础设施依赖，初始登记 v1 盘点的直接注入类并在 Task 0 重新核实。
3. **JdbcTemplateWhitelistTest**：与 A7 共用一份精确白名单来源，避免两套清单漂移；覆盖 JdbcTemplate/JdbcClient，A7 继续覆盖其他裸 JDBC。
4. **TenantConditionManifestTest**：覆盖 XML、注解、Wrapper、Java/JDBC SQL；解析 XML `<sql>/<include>` 后再归属 statement。例外来自实际 SQL、表分类、系统通道和 SharedCatalogStatements。
5. **SqlTableOwnershipTest**：从所有数据访问语句提取物理表，按表属主清单校验读写域；跨域端口迁移后删除旧 Mapper 和基线条目。无法识别的 SQL 必须显式 review，不得静默跳过。
6. **MapperXmlContractTest**：通过真实 MyBatis `Configuration` 解析全部 XML，校验 namespace、方法签名、全限定 statement ID、resultMap、TypeHandler 和 `<include>` 引用；不能只调用孤立 XML 解析器后宣称 SQL 可执行。

### 5.2 绿色棘轮

- 复用项目现有“双向集合/计数棘轮”，不引入另一套长期失败机制。
- 初始基线必须让全量测试绿色，同时阻止任何新增违例。
- 每域完成时同步删除基线条目；基线未收紧也失败，防止测试空转。
- 每个守卫增加一个探针或最小反例测试，证明导入面非空、规则确实能抓到违例。
- `tenant-sql-exceptions.json`、`sql-table-ownership.json` 和白名单只能随实际清理收紧；新增例外必须回到架构评审，而不是实施 Agent 自行登记。

### 5.3 语句覆盖矩阵

Task 0 生成 `data-access-statement-coverage.json`，至少记录：

- statement ID、所属域、物理表、SQL 形态、原测试、迁移后测试、真 PG 证据；
- 动态分支组合、空集合/NULL、排序与分页、软删、租户与系统通道；
- upsert 冲突、锁持有、并发竞争、jsonb 读写、halfvec 排名等专项证据。

不要求机械地“一语句一个新测试类”，但**不允许只有 XML 解析或每域一个复杂 SQL 用例就声明等价迁移完成**。覆盖矩阵不得存在未解释的空白项。

## 6. 任务分解

### 统一完成门槛

每个提交至少通过：受影响测试、全部架构守卫、`mvn -B -pl backend/app -am test-compile`。

每个 Task 结束至少通过：`mvn -B clean verify`、受影响真 PG 用例和语句覆盖矩阵检查。涉及 HTTP/UI/检索的域，还要通过对应 API 冒烟、既有 UI 端到端与检索回归。禁止以“后续 Task 会修”为由提交红态。

### Task 0：决策门、机器盘点与绿色基线

**主要文件**

- Create：`scripts/baselines/tenant-sql-exceptions.json`
- Create：`scripts/baselines/sql-table-ownership.json`
- Create：`scripts/baselines/data-access-statement-coverage.json`
- Create/Modify：第 5.1 节 Java 守卫及探针测试
- Modify：现有 R-2、A7，使其与新守卫共用口径
- Modify：`docs/internal/HANDOFF.md`
- Modify：蓝图/基线方案中的 D1、D2、D3 决策记录

**步骤**

- [ ] 完成 D1、D2、D3 评审并同步文档；未通过则停止。
- [ ] 机器盘点注解 SQL，解释 v1 的 298 与 R-2 的 299 差异，形成唯一基线。
- [ ] 逐条核对 SharedCatalogStatements 当前 10 条及真实 SQL，不从旧 TenantFilterGuard 白名单生成新例外。
- [ ] 生成语句—表—属主—端口—测试矩阵，特别登记 ModelUsage、AgentQuestion、VectorStoreService。
- [ ] 列出本专项确需继承 `ServiceImpl` 的单表聚合根 Repository 精确清单。
- [ ] 新守卫以绿色双向棘轮合入；全量 `mvn -B clean verify` 通过。
- [ ] 保留现有 off+guard 安全网，新增 auto+RLS 对照证据，不在本任务全局替换主隔离测试。
- [ ] 提交 `test(data): 建立数据访问治理绿色棘轮与语句属主基线`。

### Task 1：XML 基础设施与 favorite 试点

- [ ] 配置 `mapper-locations`，完成真实 MyBatis `MapperXmlContractTest`。
- [ ] 迁移 favorite 4 个方法，验证显式列、结果映射、租户自动注入与跨租户 CRUD。
- [ ] 同步下调 R-2 和覆盖矩阵，删除对应基线条目。
- [ ] 完成域测试、全量架构守卫、`mvn -B clean verify` 与真 PG。
- [ ] 暂停评审 XML、TypeHandler、覆盖矩阵形状，批准后再批量推进。
- [ ] 提交 `refactor(favorite): 注解 SQL 迁 XML 试点`。

### Task 2：跨域属主前置改造

**Model/Agent**

- [ ] 在 model `api` 定义 `ModelReferenceProvider` 与专用投影，由 knowledge、agentmanagement 分别实现。
- [ ] 删除 `ModelUsageMapper`，ModelService 改为聚合各 Provider 结果，保持占用详情和排序语义。
- [ ] 将 AgentQuestion 的 chunk/KB/tag 查询迁入 knowledge `api`，定义 Condition 与专用 Projection。
- [ ] 删除 `AgentQuestionMapper`，agentmanagement 只调用 knowledge `api`；覆盖动态范围、随机候选池、空集合及无结果语义。

**VectorStoreService**

- [ ] 将知识库租户解析移出 engine：采用 retrieval `spi` 窄端口，或由 app 在索引写命令中提供已验证的租户；SPI 的 KB ID 保持 String。
- [ ] 删除 engine 对 `knowledge_bases` 的 JDBC 查询；保留 embeddings 向量 JDBC 并加入精确白名单。
- [ ] 验证同批跨租户拒绝、KB 不存在拒绝、正常向量写入和跨租户 RLS。
- [ ] 更新 R-1/A7/表属主清单及覆盖矩阵。
- [ ] 提交 `refactor(data): 跨域引用与向量索引归属先收回属主端口`。

### Task 3：model / vectorstore / websearch / customer

- [ ] ModelUsage 已在 Task 2 删除，不再创建对应 XML；本任务处理 VectorStore、WebSearchProvider、Customer、Passport 的实际剩余语句。
- [ ] Model 引用检查使用 Task 2 的 `ModelReferenceProvider`；本任务新增 `VectorStoreReferenceProvider` 并由 knowledge 实现，不保留 knowledge_bases/custom_agents 直查。
- [ ] vectorstore/websearch 的 jsonb 读写同时配置 resultMap 与参数 TypeHandler。
- [ ] Passport 继续走受控系统通道；Customer 删除手写租户条件。
- [ ] 跑域测试、真 PG、架构守卫及必要的 API 冒烟。
- [ ] 提交 `refactor(base-data): 小域数据访问与跨域引用收口`。

### Task 4：auth / datasource / agentmanagement

- [ ] AgentQuestionMapper 已在 Task 2 删除，不在本任务硬迁 5 个方法。
- [ ] 迁移 TenantAPIKey、Tenant、**User（`insertTenantless` 全限定注解）**、DataSource、SyncLog、CustomAgent 的实际剩余语句。
- [ ] 平台 Key 的 `tenant_id IS NULL` 只保留在已登记平台系统通道；租户 Key 由 TenantLine 注入。
- [ ] CustomAgent 只保留当前本租户 CRUD 语义，不新增共享目录 OR 条件。
- [ ] `TenantStorageQuotaAdapter` 最终调用 TenantRepository/tenant api，不在 Adapter 直接依赖 Mapper。
- [ ] 完成 jsonb 往返、平台/租户 Key、配额更新和共享目录真实调用路径测试。
- [ ] 提交 `refactor(auth-data): 认证数据源与 Agent 数据访问收口`。

### Task 5：session / channel

- [ ] 迁移 Session、Message、MessageSuggestion、IM/Embed/ChannelSession Mapper。
- [ ] 保留 owner scope、公共 String ID、唯一键、排序和 upsert 语义。
- [ ] 解决 Task 0 登记的两处跨域读：`ImChannelMapper#listByTenantWithAgent` → agentmanagement `api`；
      `SessionMapper#selectImPlatform/countPaged/queryPaged` → channel `api`，不把对方表搬进本域 XML。
- [ ] 按 D1 决定处理 H2；若去 H2，先迁移受影响测试到 PG，再删除方言分支。
- [ ] 覆盖全部 jsonb 读写、动态分支、空集合、建议集冲突和渠道 CRUD。
- [ ] 提交 `refactor(session-data): 会话与渠道 Mapper 迁 XML`。

### Task 6：mcp

- [ ] 迁移 metadata、service、approval、OAuth token/client Mapper。
- [ ] 保留 upsert、版本护栏、审批状态机和外部 String ID。
- [ ] 共享目录以实际登记语句为准，不机械维持 v1 的 8 条。
- [ ] 覆盖冲突更新、状态并发、内置/租户可见性与跨租户写入。
- [ ] 完成后暂停审查 B 类目录清单，再进入大域。
- [ ] 提交 `refactor(mcp): MCP Mapper 与共享目录语义迁移`。

### Task 7：knowledge（wiki）

- [ ] 迁移 WikiPage、WikiFolder、WikiPageRevision、TaskPendingOp、WikiPageIssue。
- [ ] 保留树查询、链接图、版本追加、软删与 `FOR UPDATE SKIP LOCKED`。
- [ ] 用并发测试证明任务领取不重复，不只验证 SQL 字符串含 SKIP LOCKED。
- [ ] 清理 A 类租户条件并同步例外/覆盖矩阵。
- [ ] 提交 `refactor(wiki): Wiki Mapper 与任务领取语义迁移`。

### Task 8：knowledge（tag/chunk/span）

- [ ] 迁移 KnowledgeTag、Chunk；KnowledgeSpan 的 JDBC 批量 upsert 一并迁 XML。
- [ ] 保留 seq_id、软删、引用统计、KB/knowledge/tag 索引谓词与分页语义。
- [ ] grep 工具需要的知识检索由 knowledge `api` 提供，session/agenttools 不再直查表。
- [ ] 覆盖空集合、批量计数补零、软删引用、chunk 重建与 Span 批量写。
- [ ] 提交 `refactor(knowledge): 标签分块 Span 与检索端口收口`。

### Task 9：memory（item/topic/subject）

- [ ] 迁移 MemoryItem、MemoryTopicStat、MemorySubject Mapper。
- [ ] 保留括号优先级、排序破平局、COALESCE、scope 子查询、行锁和 upsert。
- [ ] 行锁方法只提供 Repository 原子操作，事务在 Task 12 的 Service 用例收口；本任务不得先给 Repository 批量加事务。
- [ ] 完成活跃条目、归档、锁、topic upsert 和向量积压子查询真 PG 测试。
- [ ] 提交 `refactor(memory): 条目主题主体 Mapper 迁 XML`。

### Task 10：memory（embedding/affinity/extraction/tombstone）

- [ ] 迁移其余 Memory Mapper，复合键不引入代理 `id`。
- [ ] halfvec 使用 XML 文本 cast 或明确的专用 TypeHandler，不新增 memory JDBC 白名单。
- [ ] 新增真实 PG 的 `<=>` 数据库排名、向量列回填、维度过滤、跨主体/跨租户隔离测试，覆盖当前测试盲区。
- [ ] 保留游标、失败区间、affinity 与 tombstone 语义。
- [ ] 提交 `refactor(memory): 向量亲和抽取 Mapper 与 PG 证据补齐`。

### Task 11：其余 JDBC 收敛与工具 fail-closed

- [ ] 收敛 HousekeepingService、KnowledgeStartupRecovery、StartupTaskRecovery、StorageBackendRepository、ResourceRepository、VectorStoreConfigService、SkillCatalogService、AgentToolKbBackends、AgentWebPages。
- [ ] 系统维护复用现有 TenantLine system skip 和 TenantSystemScope，补齐显式系统调用注册及真实 PG 启动/维护测试。
- [ ] storage 对 tenants 的写改走 tenant `api`；storage/vectorstore 引用计数走对应 Provider。
- [ ] 按 D3 删除生产工具主数据源回退，验证 ragagent_tool 非特权、只读、statement timeout、RLS 与无系统放大。
- [ ] 每迁一个文件同步收紧 A7/JdbcTemplate 白名单与表属主清单。
- [ ] 提交 `refactor(jdbc): 业务 JDBC 收敛与工具只读账号强制`。

### Task 12：Repository 收口与 Memory Service 事务

- [ ] 重新核实并清理全部非 Repository 的 MyBatis Mapper 注入，含 Adapter、Service、OAuthManager 和 Wiring。
- [ ] Repository 出入参使用 Entity/Condition/专用投影，不暴露 Mapper，不返回 Map。
- [ ] 按 Task 0 精确清单改造单表聚合根 ServiceImpl；多表聚合继续组合 Mapper。
- [ ] 将 Memory 需要锁与多表原子写的用例事务移到 Service 公开方法。
- [ ] 修改 MemoryRepository、MemoryItemStore、MemoryVectorStore、MemoryIndexStore 及实际 Service 调用方，删除 MemoryTxTemplate 和所有 `tx.withSubject`。
- [ ] 增加异常回滚、锁持有、并发租约、提交后动作测试；事务内不得引入外部调用。
- [ ] 提交 `refactor(repository): Mapper 入口收口与 Memory Service 事务重建`。

### Task 13：租户例外清零与 TenantFilterGuard 退役

- [ ] 确认各域 A/C 手写租户条件已在对应域清零，本任务不再承担集中补迁。
- [ ] 将 PostgresTenantIsolationIT/PostgresTenantLineAutoIT 的 auto+RLS 覆盖扩至 A/B/C/D、INSERT/UPDATE/DELETE、系统通道和工具角色；旧 off+guard 断言在新证据等价后删除。
- [ ] 最终例外只保留经审查的 B 类共享读、D 类系统通道、登记的系统维护和 retrieval-engine 索引谓词；tenants 始终按 C 类统计。
- [ ] 删除 TenantFilterGuard 与 MybatisPlusConfig 注册。
- [ ] 同步处理 TenantFilterGuardTest、TenantFilterGuardWhitelistTest、FullTableWriteGuardTest、MapperGuardReferenceTest 及相关脚本/配置。
- [ ] 保留 SoftDeleteFilterGuard/FullTableWriteGuard，并验证目标拦截器顺序。
- [ ] 全量测试与 PG 隔离矩阵绿色后才允许提交；本任务没有“预期先红、以后再修”的步骤。
- [ ] 提交 `refactor(tenant): 退役 TenantFilterGuard 并固化 auto RLS 证据`。

### Task 14：收尾与蓝图验收衔接

- [ ] 注解 SQL、Map 返回、跨域表访问、非白名单 JDBC、非属主写、A/C 手写租户条件全部清零。
- [ ] 删除 `scripts/check-mapper-annotations.py` 及 run-guards 对应条目，保留其他专项仍需要的守卫。
- [ ] 语句覆盖矩阵无未解释空白；所有基线集合为空或只剩批准的精确例外。
- [ ] 更新 HANDOFF、packages/port-map、README 及 D1/D2/D3 决策回写。
- [ ] 执行完整验证：

```bash
mvn -B process-test-classes
mvn -B clean verify
RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify
python3 scripts/checks/check-schema-parity.py
python3 scripts/checks/check-tenant-table-classification.py
python3 scripts/checks/check-tenant-rls-policies.py
cd frontend && npm run type-check && npm test
```

- [ ] 对涉及域执行蓝图要求的 API 冒烟、既有 UI 端到端与检索回归；不得用前端单测替代这些证据。
- [ ] 提交 `docs(data): 数据访问治理收尾与验收证据回写`。

## 7. 最终验收清单

1. 全部后端主码无 SQL 注解；所有自定义 SQL 位于 Mapper XML，真实 MyBatis 配置解析通过。
2. Mapper 只由所属域 Repository/Mapper 基础设施引用，无误伤 ObjectMapper 的宽松规则。
3. XML、注解、Wrapper、Java/JDBC SQL 均无未批准跨域表访问；每张表只有一个写属主。
4. Mapper/Repository 不返回 `Map<String,Object>`；jsonb/vector 读写两侧 TypeHandler 或 cast 证据完整。
5. A/C 业务 SQL 无手写 `tenant_id`；B/C/D、系统通道和 engine 例外分类一致、逐条有测试。
6. JDBC 只剩精确白名单；VectorStoreService 不再直查 knowledge_bases；白名单类也无越权 SQL。
7. 生产受控 SQL 无主播 DataSource 回退；ragagent_tool、只读、超时、RLS 与系统通道限制均有真 PG 证据。
8. MemoryTxTemplate 删除；Memory 事务位于 Service，回滚、锁和并发用例通过。
9. R-2/A7/新守卫全部绿色且基线收紧；TenantFilterGuard 及其全部测试、配置和脚本引用同步退役。
10. 语句覆盖矩阵完整；halfvec 数据库排名、upsert、锁、动态分支、空集合、软删、跨租户 CRUD 无未解释空白。
11. D1/D2/D3 已批准并回写；蓝图/基线方案不再互相矛盾。
12. 全量 Maven、真 PG、schema/RLS 守卫、前端检查及涉及域的 API/UI/检索回归通过。

## 8. 风险与回退

| 风险 | 处理原则 |
|---|---|
| XML 改写改变语义 | 先表征测试和 BoundSql 对比，再做真 PG；动态分支必须逐支验证 |
| jsonb/vector 只配读不配写 | 同时审查 resultMap 与参数 TypeHandler/cast，做往返测试 |
| TenantLine 无法解析复杂 SQL | 阻止该域验收并回退本域；不得新增 A/C 永久例外或关闭 RLS |
| 跨域端口改变结果形状/排序 | 使用专用投影与表征测试，Provider 分别覆盖 knowledge 与 agentmanagement |
| 系统维护跨租户放大 | 显式系统通道注册、purpose、非工具角色和启动/维护真 PG 测试 |
| 共享目录内置行不可见 | 以实际语句审查 SharedCatalogStatements，覆盖普通读与 selectWithCursor |
| Memory 锁提前释放或部分提交 | Service 事务、并发与回滚测试未通过不得删除 MemoryTxTemplate |
| 工具账号未配置导致权限放大 | 生产 fail-closed；不得恢复默认主数据源回退 |
| 共享基础设施回退影响其他域 | application 配置、TenantLine、DataSource、Guard、事务等共享改动必须整体回退，不能声称只回退单域 |

回退单位是“域代码 + XML + 端口 + 测试 + 守卫基线 + 配置”的完整提交。删除 Guard、切换工具数据源或修改共享事务边界前保留提交锚点；恢复旧 Guard 时必须同时恢复其测试与配置，不能只恢复一个 Java 文件。

## 9. 执行顺序与估算口径

推荐顺序：

**决策门 → Task 0 → Task 1 试点评审 → Task 2 跨域前置 → Task 3～10 按域迁移 → Task 11 JDBC → Task 12 Repository/事务 → Task 13 Guard 退役 → Task 14 全量验收。**

v1 的 29～42 人日估算撤回。Task 0 形成准确的语句、跨域端口、H2 测试迁移和既有守卫改造清单后重新估算；Task 1、Task 2 完成后再校准一次。估算必须单独计入：

- Model/Agent/VectorStoreService 跨域端口改造；
- H2 → Testcontainers PostgreSQL 的测试迁移；
- 298/299 基线差异核对与语句覆盖矩阵；
- Memory Service 事务与并发测试；
- API/UI/检索回归及既有守卫同步修改。
