# 租户插件 + RLS 改造 · PR 0 基线与表分类（2026-11-26）

- 上游方案：[tenant-plugin-rls-remediation-2026-11-26.md](tenant-plugin-rls-remediation-2026-11-26.md) §12 PR 0
- 本批性质：**无行为变化**（唯一 Java 改动是把已存在的 `customers` 纳入探测注册表）
- 分类单一事实源：`scripts/baselines/tenant-table-classification.json`，由 `scripts/checks/check-tenant-table-classification.py` 与迁移、`TenantFilterGuard.TENANT_TABLES` 三方对账
- 未执行：DDL、数据回填、角色与 RLS、TenantLine 插件（分别在 PR 1~PR 4）

## 1. 本批读数

| 项 | 读数 | 复现命令 |
|---|---:|---|
| 物理表 | 57 | `python3 scripts/checks/check-tenant-table-classification.py --verbose` |
| 分类 A / B / C / D | 48 / 4 / 1 / 4 | 同上 |
| 含 `tenant_id` 的表 | 48 | 同上 |
| 无 `tenant_id` 的表 | 9（其中 5 张待加列） | 同上 |
| `TenantFilterGuard.TENANT_TABLES` | 47 → **48**（补 `customers`） | 同上（F3） |
| `ALLOWED_STATEMENTS` | 73（认证 8 · 调度 5 · 跨空间关系 4 · 按 id/父键 51 · 内部任务队列 5） | `grep -c` 类注释族别 |
| 注释 SQL 中含 `tenant_id` 的方法 | 201 条 / 29 个 Mapper（附录 A） | 见 §6 扫描口径 |
| Wrapper 租户条件 | `.eq(...::getTenantId)` 89 处 / 18 文件 | 见 §6 |
| Wrapper 租户赋值 | `.set(...::getTenantId)` 4 处（写入，保留） | 见 §6 |
| JdbcTemplate `tenant_id` 参数 | 27 处 | 见 §6 |
| `tenant_id` 文本分布 | 125 文件 / 486 次（方案记为 126 / ~496，差异见 §7） | `grep -rho` |
| 契约金片 | 1366（键签名） | `python3 scripts/checks/check-contract-sync.py` |
| OpenAPI 快照 | 308 路径 / 250 schema | `backend/app/src/test/resources/contracts/openapi-snapshot.json` |
| 路由 / 规则 | 395 / 383 | `python3 scripts/checks/check-route-policy.py` |
| schema 对账 | 迁移 V1 55 表 / 测试 57 表 | `python3 scripts/checks/check-schema-parity.py` |
| 守卫总数 | 53 → **54** | `grep -c '^run ' scripts/run-guards.sh` |

## 2. 表分类（57 = A 48 + B 4 + C 1 + D 4）

**A 类（48）**：PR 0 时 43 张已有 `tenant_id` + 5 张待加列；PR 1 已补齐 5 列（`V11__tenant_columns_expand.sql`）。权威父行：

| 表 | 权威父行 | 状态 |
|---|---|---|
| `embeddings` | `knowledge_bases.id = knowledge_base_id` | present（PR 1） |
| `messages` | `sessions.id = session_id` | present（PR 1） |
| `knowledge_processing_spans` | `knowledges.id = knowledge_id` | present（PR 1） |
| `knowledge_tag_relations` | `knowledges.id = knowledge_id` | present（PR 1） |
| `resource_access_grants` | `resources.id = resource_id` | present（PR 1） |

**B 类（4）**：`skills`（内置 = `tenant_id IS NULL`）、`models` / `mcp_services` / `custom_agents`（内置 = `is_builtin`）。

**C 类（1）**：`tenants`（租户键 = `id`）。

**D 类（4）**：`users`（`tenant_id` 仅是 home 元数据）、`auth_tokens`、`passports`、`system_settings`。

守卫的双向棘轮：新增表未登记分类即红；分类里的表在迁移中消失即红；A 类 `pending` 表一旦加上列即红（逼迫 expand 批次同步改状态）；`probeRegistry=true` 集合必须与 `TENANT_TABLES` 完全一致。

红态探针（2026-11-26 实测，四项均红后还原复绿）：

1. 加未分类的 `CREATE TABLE probe_unclassified` → `F1 未分类的新表`
2. 从分类 JSON 删 `customers` → `F1 未分类的新表：customers`
3. 从 `TENANT_TABLES` 删 `customers` → `F3 分类要求探测但未登记：customers`
4. 把 `messages` 的 `columnState` 写成 `present` → `F2 声明已有租户列，但迁移里没有 tenant_id`

## 3. 白名单族别（73 条）

| 族别 | 条数 | 说明 |
|---|---:|---|
| 认证面 | 8 | 按 hash / bot 身份 / 邮箱定位，请求期无租户上下文 |
| 调度面 | 5 | IM 渠道投递、数据源同步、过期附件回收，天然跨租户 |
| 跨空间身份关系面 | 4 | 成员 / 邀请 / 收藏按 user 维度 |
| 按 id / 父键传递 | 51 | 上层守卫（requireKb / ChunkAccessGuard）校验归属 |
| 内部任务队列 | 5 | `(task_type, scope, scope_id)` 三元组即租户边界 |

白名单只在本批存档；删除计划见方案 §12 PR 5+ 与最终 PR。**不得**把本表当作“已确认安全”的证据——每一项的保留理由仍需在删条件时逐条复核。

## 4. 现有行为基线（后续批次对照用）

- **契约金片**：1366 份键签名，`check-contract-sync.py` 逐份校验；重录需签字。
- **OpenAPI 快照**：308 路径 / 250 schema，`OpenApiExportTest` drift 即红。
- **真实 SQL 结果**：`GrepChunksRecordingTest`（grep_chunks 的 `~*` 正则、scopeClause OR、`created_at DESC LIMIT 500`、COUNT 回填）与 `DatabaseQueryRecordingTest` 已在真 PG 上录制；CI 用 ParadeDB 同镜像跑。
- **分页 COUNT**：`TenantCatalogContractTest`（`items` + `total`）、`WikiContractTest`（`pages/total/page/pageSize/totalPages`）、`ChunkContractTest`、`ListKnowledgeChunksRangeTest` 断言现有分页信封。
- 这两类测试当前都用 `ZZ_PG_JDBC` 默认账号（`postgres`）建种子与执行；**PR 3 必须拆 owner/app 角色后再当作 RLS 证据**（方案 §11.1）。

## 5. 与本批方案基线的差异

| 项 | 方案记录 | 实测 | 处置 |
|---|---|---|---|
| `tenant_id` 文本分布 | 126 文件 / 469~470 处可执行口径 | 125 文件 / 486 次（含注释与 DTO） | 只作存档；验收按 Mapper 方法级清单，不按文本数 |
| `ALLOWED_STATEMENTS` 注释 | 72 | 73 | 本批修正注释 |
| `TENANT_TABLES` | 缺 `customers` | 确认缺失，已补 | 本批完成 |
| 迁移版本号 | V11/V12/V13 逻辑名 | 当前最新为 V10 | PR 1 使用当时下一个可用版本号 |

## 6. 扫描口径（可复现）

```bash
# 表分类（守卫本体）
python3 scripts/checks/check-tenant-table-classification.py --verbose

# 注释 SQL 中含 tenant_id 的方法：解析 @Select/@Insert/@Update/@Delete 注解块
# Wrapper 条件 / 赋值
grep -rn '\.eq([A-Za-z]*::getTenantId' backend/app/src/main/java --include='*.java' | wc -l
grep -rn '\.set([A-Za-z]*::getTenantId' backend/app/src/main/java --include='*.java' | wc -l
# JdbcTemplate 参数
grep -rn '"tenant_id", ' backend/app/src/main/java --include='*.java' | wc -l
```

## 7. 附录 A：Mapper 方法级 `tenant_id` 清单（201 条）

口径：注解 SQL 文本包含 `tenant_id` 即计入，**不区分**“归属谓词 / 写入列 / 语义条件”。逐条分类留到各域 PR（方案 §10），本批只做快照。标 `(白名单)` 者同时在 `ALLOWED_STATEMENTS`。

### com/ragagent/agentmanagement/mapper/AgentQuestionMapper.java

- SELECT listRecommendedFaqChunks
- SELECT listRecentDocumentChunksWithQuestions
- SELECT findKbs (白名单)
- SELECT findTags
- SELECT listKnowledgeIdsByTagIds

### com/ragagent/agentmanagement/mapper/CustomAgentMapper.java

- SELECT getByIdAndTenant
- SELECT listByTenant
- INSERT insertAgent
- UPDATE updateAgent
- UPDATE softDelete

### com/ragagent/auth/apikey/mapper/TenantAPIKeyMapper.java

- SELECT listByTenant
- SELECT selectByIdForTenant
- INSERT insert
- UPDATE updateForTenant
- UPDATE revokeForTenant

### com/ragagent/channel/mapper/ChannelSessionMapper.java

- SELECT findUserSession
- SELECT findThreadSession
- INSERT insert
- SELECT findUserSessionIds

### com/ragagent/channel/mapper/EmbedChannelMapper.java

- SELECT listByAgent
- SELECT listByTenant
- INSERT insertChannel
- UPDATE updateSsoSecrets
- DELETE deleteHard
- UPDATE softDelete

### com/ragagent/channel/mapper/ImChannelMapper.java

- SELECT getByIdAndTenant
- SELECT listByAgent
- SELECT listByTenantWithAgent
- INSERT insertChannel
- UPDATE softDelete
- DELETE deleteHardByAgent

### com/ragagent/customer/mapper/CustomerMapper.java

- SELECT findActive
- SELECT findActiveById
- SELECT listPaged
- SELECT countPaged
- UPDATE updateStatus
- UPDATE updateProfile
- UPDATE softDelete

### com/ragagent/favorite/mapper/UserResourceFavoriteMapper.java

- SELECT list
- SELECT find
- INSERT insert
- DELETE delete

### com/ragagent/knowledge/mapper/ChunkMapper.java

- SELECT selectIdsByTag
- UPDATE updateAllFieldsExceptSeqId
- SELECT findFaqDuplicateChunk

### com/ragagent/knowledge/mapper/KnowledgeTagMapper.java

- SELECT selectTagsWithKnowledgeId
- SELECT selectByTenantAndIds
- SELECT selectKnowledgeIdsByTagIds
- SELECT selectByTenantAndSeqId
- SELECT selectByTenantAndSeqIds
- SELECT selectByTenantKbAndName
- SELECT listByKB
- INSERT insertTag
- INSERT insertTagPg
- DELETE deleteUnusedTags
- SELECT selectByTenantAndId
- SELECT listByKBKeyword
- SELECT countByKB
- UPDATE updateTag
- DELETE deleteByTenantAndId
- SELECT countKnowledgeRefs
- SELECT countChunkRefs
- SELECT batchCountKnowledgeRefs
- SELECT batchCountChunkRefs

### com/ragagent/knowledge/wiki/mapper/WikiPageMapper.java

- SELECT listRecentForSuggestions

### com/ragagent/knowledge/wiki/mapper/WikiPageRevisionMapper.java

- INSERT insertSnapshotDoNothing

### com/ragagent/mcp/mapper/McpMetadataMapper.java

- SELECT getMetadata
- SELECT listSummariesPostgres
- SELECT listSummariesDefault
- UPDATE updateIfNotOlder
- SELECT countByKey
- INSERT insertSnapshot
- SELECT selectSyncedAt

### com/ragagent/mcp/mapper/McpOAuthClientMapper.java

- SELECT find
- UPDATE updateExisting
- DELETE deleteForService

### com/ragagent/mcp/mapper/McpOAuthTokenMapper.java

- SELECT findForPrincipal
- UPDATE updateExisting
- DELETE deleteForPrincipal
- UPDATE tryAcquireLease
- UPDATE releaseLease

### com/ragagent/mcp/mapper/McpServiceMapper.java

- SELECT getByIdForTenant
- SELECT listForTenant
- SELECT listEnabledForTenant
- SELECT listByIdsForTenant
- UPDATE updatePartial
- UPDATE softDelete

### com/ragagent/mcp/mapper/McpToolApprovalMapper.java

- SELECT listByService
- SELECT selectRequireApproval
- SELECT selectEnabled
- UPDATE updatePolicy
- INSERT insertPolicy

### com/ragagent/memory/mapper/MemoryDocAffinityMapper.java

- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- UPDATE bump
- SELECT selectByKnowledgeIds
- SELECT topAffinity
- SELECT selectScopedById
- SELECT countFamiliar
- SELECT listFamiliar
- DELETE deleteScoped
- DELETE deleteAllInScope

### com/ragagent/memory/mapper/MemoryExtractionSessionMapper.java

- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- INSERT upsertBumpPostgres
- UPDATE bumpExisting
- SELECT listPending
- SELECT countPendingProbe
- SELECT selectBySessionId
- UPDATE checkpoint
- UPDATE recordFailure

### com/ragagent/memory/mapper/MemoryItemEmbeddingMapper.java

- INSERT upsertPostgres
- INSERT insertRow
- SELECT selectByItemId (白名单)
- DELETE deleteByItemId
- DELETE deleteAllInScope
- SELECT selectByItemIds
- SELECT selectScopedVectors
- SELECT selectPendingVectorColumn
- SELECT rankInDatabase

### com/ragagent/memory/mapper/MemoryItemMapper.java

- SELECT selectScoped
- SELECT countByStatus
- SELECT listActiveByKinds
- SELECT listActiveResident
- SELECT countListItems
- SELECT listItems
- SELECT listLive
- SELECT findLiveByKey
- SELECT listByNormalizedKey
- SELECT selectByIds
- DELETE deleteScoped
- DELETE deleteAllInScope
- SELECT selectSurvivorIds
- UPDATE archiveExcept
- UPDATE expireOverdue
- UPDATE touchUsed
- SELECT itemsMissingEmbeddings
- UPDATE supersedeByIds
- UPDATE supersedeItem
- UPDATE supersedeProposalsOf
- UPDATE updateItemContent
- UPDATE supersedePendingReplacements
- UPDATE supersedeForConfirm
- UPDATE activateItem

### com/ragagent/memory/mapper/MemorySubjectMapper.java

- SELECT selectByScope
- SELECT selectByScopeForUpdate
- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- UPDATE updateEnabled
- UPDATE updateBlock
- UPDATE saveExtractionState
- UPDATE updateLastExtractedAt
- UPDATE markConsolidated
- UPDATE markForcedConsolidated
- DELETE deleteByScope

### com/ragagent/memory/mapper/MemoryTombstoneMapper.java

- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- SELECT selectNewestIds
- DELETE deleteExcept
- SELECT listTombstones
- SELECT countByFingerprint
- SELECT countBySourceMessage

### com/ragagent/memory/mapper/MemoryTopicStatMapper.java

- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- UPDATE bumpHits
- UPDATE updateAliases
- UPDATE rename
- UPDATE markPromoted
- SELECT selectByKey
- SELECT countByKey
- SELECT selectScopedById
- SELECT topTopics
- SELECT countUnpromoted
- SELECT listUnpromoted
- DELETE deleteScoped
- DELETE deleteAllInScope

### com/ragagent/model/mapper/ModelUsageMapper.java

- SELECT listKnowledgeBaseRows
- SELECT listCustomAgentRows

### com/ragagent/session/mapper/MessageSuggestionMapper.java

- INSERT insertIfAbsentPostgres
- INSERT insertIfAbsentOther
- INSERT insertEvent

### com/ragagent/session/mapper/SessionMapper.java

- SELECT selectImPlatform
- SELECT countSessionExists
- UPDATE updateLastRequestState
- SELECT queryPaged
- SELECT listEmbedVisitorSessions
- UPDATE claimVisitorSessions
- SELECT listEmbedCustomerSessions
- SELECT selectActivityByCustomers
- SELECT selectIdsByCustomer
- UPDATE softDeleteByCustomer

### com/ragagent/vectorstore/mapper/VectorStoreMapper.java

- SELECT getById
- SELECT list
- UPDATE updateName
- UPDATE updateConnectionConfig
- UPDATE delete

### com/ragagent/websearch/mapper/WebSearchProviderMapper.java

- SELECT getById
- SELECT list
- UPDATE update
- UPDATE delete
- UPDATE clearDefault

## 8. 本批改动、验证与回退

**改动**

1. 新增 `scripts/baselines/tenant-table-classification.json`（57 表分类 + 5 张待加列 + `probeRegistry`）。
2. 新增 `scripts/checks/check-tenant-table-classification.py`（F1 覆盖 / F2 列一致 / F3 注册表对账），接入 `scripts/run-guards.sh`。
3. `TenantFilterGuard.TENANT_TABLES` 补 `customers`（47 → 48），注释同步为当前事实。
4. `TenantFilterGuardTest` 新增 `customersRegistered`（无谓词红 / 带谓词放行）。

**验证**

- `python3 scripts/checks/check-tenant-table-classification.py --verbose` → 绿（57 = 48/4/1/4，注册表 48 一致）。
- 四项红态探针 → 均红，还原后复绿（§2）。
- `TenantFilterGuardTest` 定向测试 → 绿（见批次报告）。
- 守卫全量与全量闸门 → 见批次报告（HANDOFF §12 回填）。

**回退点**

- 纯增量：删两个 `scripts/` 新文件 + 还原 `TenantFilterGuard` 的 `customers` 条目即可，无 DDL、无数据变更。
- `customers` 的探测在 enforce 档下会拦截“无租户谓词”的 SELECT；该表当前所有查询都显式带 `tenant_id`，无已知旁路。

## 9. PR 1：expand schema + 写入路径填值（2026-11-26）

**迁移**：`migrations/versioned/V11__tenant_columns_expand.sql`

- 5 表加可空 `tenant_id`（enforce 批次再设 NOT NULL）；未引入兼容触发器（系统未上线，写路径同批改造）。
- 回填：`embeddings` 按 ctid 每批 10000 行；其余按父键集合更新。回填后发现 NULL 或 `knowledge_tag_relations` 父子租户冲突即 `RAISE EXCEPTION` 中止，不猜归属。
- 索引：`idx_embeddings_tenant_kb`、`idx_messages_tenant_session_created`、`idx_kpspan_tenant_knowledge_attempt`、`idx_ktr_tenant_knowledge`、`idx_ktr_tenant_tag`、`idx_resource_access_grants_tenant_resource`。
- H2 `TestSchema` 同步 5 列；`check-schema-parity` 与分类守卫 F2 均绿。

**写入路径（全部从权威父行填值）**

| 表 | 收口点 | 填值来源 / 失败语义 |
|---|---|---|
| `embeddings` | `VectorStoreService.saveIndexRows` / `PgVectorEngineRepository.insertCopyBatch`、`moveKnowledgeIndices` | 按 KB 集合一次查 `knowledge_bases.tenant_id`；同批跨租户或 KB 缺失即抛；copy/move 校验源/目标同租户 |
| `messages` | `MessageService.createMessage` → `MessageRepository.create` | 从已加载 session 复制；缺租户直接抛（不写 NULL） |
| `knowledge_processing_spans` | `SpanTracker` handles → `KnowledgeSpanRepository.upsert` | `openAttempt(kid, tenantId, …)` 起 root，子 span 继承；仓储对 `tenantId<=0` 按 `knowledges` 父行兜底 |
| `knowledge_tag_relations` | `KnowledgeTagBatchService` → `KnowledgeTagMapper.insertRelation` | 从已校验的 knowledge/tag 租户传入 |
| `resource_access_grants` | `ResourceCatalogService` → `ResourceRepository.createGrant` | 从 `StoredResource.tenantId` 复制 |

**验证**

- 真 PG 隔离库跑完整迁移链 V1~V11：5 表回填后 `tenant_id=910001`，6 个索引齐；跨租户 tag 关联探针使 V11 中止并输出“1 行父子租户冲突”（临时库已清理）。
- H2 定向测试：`PgVectorEngineRepositoryTest` 8 · `MessageRepositoryTest` 21 · `KnowledgeSpanRepositoryTest` 9 · `StorageWriteFaceContractTest` 7 · `KnowledgeTagRelationTenantTest` 1，全绿。
- 全量闸门读数见 HANDOFF §12。

## 10. PR 2：数据库身份绑定 + 系统通道（2026-11-26）

**框架原语**（`framework/persistence`，与 `framework/tenant` 的词汇面分开）

- `TenantDatabaseScope`：NORMAL = `TenantContext.currentTenantId()`（正整数），0/负数/缺失归一空串；SYSTEM 只能经受控入口进入。
- `TenantAwareDataSource`：PG 生效（H2 由装配层直通）。借出绑定（事务内 `set_config(..., true)`，自动提交 `false`）；归还会话级清空并回读校验，失败 `abort` 物理连接；事务内作用域切换走 `rebindCurrentTransaction()`。
- `TenantSystemScope`：嵌套快照恢复，Java 身份不动；进入/退出各触发一次事务内重绑。
- `@IgnoreTenant(purpose)` + `TenantSystemChannelAspect`（优先级高于事务）。
- `scripts/baselines/system-channels.json` + `SystemChannelRegistryTest`：44 条用途逐条比对，新增/改 purpose/标到非公开方法都红。

**首批通道**

D 类四表仓储（UserRepository/AuthTokenRepository/PassportRepository/SystemSettingRepository）、API Key 按 hash 与平台管理、跨空间成员/邀请读取、capability token 按 hash 定位 resource、数据源与同步日志的全局发现/清理、启动恢复与超时清理、内置模型 reconciler。

API Key last-used：认证早于 `TenantContext` 填充，改为在调用线程捕获快照并附带 `key.tenantId`；平台 Key（`tenant_id=NULL`）才走 `TenantSystemScope`。

**验证**

- 框架单测 10（取值/嵌套/异常/重绑/假 JDBC 绑定与清理）。
- 应用单测 26（切面 2、清单 1、API Key 服务 26 内新增 2 条 last-used 作用域断言）。
- H2 全量测试不受影响；真 PG 的 RLS 隔离矩阵按方案 §11 留到 PR 3。

## 11. PR 3：角色 + FORCE RLS + 策略（2026-11-26）

`migrations/versioned/V12__tenant_rls_roles_and_policies.sql`

- 角色：`ragagent_owner` / `ragagent_app` / `ragagent_tool`（不存在才创建；已存在只收紧
  NOSUPERUSER/NOBYPASSRLS/NOCREATEDB/NOCREATEROLE，不动 LOGIN/密码）。
- 函数：`ragagent_system_scope()` / `ragagent_tenant_id()`，SECURITY INVOKER；system 名单只含
  app/owner，tool 即使伪造 `app.tenant_id='system'` 也无行。
- 策略：A 48 表 `tenant_isolation`；B 4 表 `tenant_directory_{read,insert,update,delete}`；
  C `tenants` 用 `id`；D 4 表 `system_only`。全部 ENABLE + FORCE。
- 收紧：五列 `SET NOT NULL`，仍有 NULL 即中止。
- 授权：app 全表 DML + 序列；tool 只读 `knowledge_bases`/`knowledges`/`chunks`；
  `flyway_schema_history` 收回 app 写权限。
- 配置：`DB_APP_USER/DB_APP_PASSWORD`（运行时）与 `DB_OWNER_USER/DB_OWNER_PASSWORD`
  （Flyway），未设置时回落 `DB_USER/DB_PASSWORD`；启动断言 app/tool 必须非超级用户、
  非 BYPASSRLS、非表属主，其它账号只告警（本地 postgres 仍是唯一偏差）。

**验证**

- `scripts/checks/check-tenant-rls-policies.py`：57 表 ENABLE+FORCE+策略、角色、函数、授权、NOT NULL；
  四项红态探针（删 ENABLE / 删 tool 授权 / 改 SECURITY DEFINER / 删 B 读策略）实测可红。
- `TenantRlsPolicyPostgresTest`（真 PG）：临时库跑 V1~V12，`SET ROLE` 切换 app/tool/owner，
  覆盖 A/B 读写删越权、D 类与空上下文、tool 无 system 且不可写、owner FORCE、五列 NOT NULL，6/6。
- 独立临时库脚本：22 项断言全 PASS（含 INSERT 他租户被 RLS 拒绝、非法 tenant 值报错）。
- 未做：连接池复用/认证全链/pgvector 的真 PG 矩阵（PR 4 与各域 PR），部署脚本启用 LOGIN 与
  属主迁移（部署步骤，非迁移内容）。

## 12. PR 4：TenantLine 共存（2026-11-26）

**实现**

- `TenantLineInterceptor`（继承 MP `TenantLineInnerInterceptor`）：system 作用域对 SELECT 与
  INSERT/UPDATE/DELETE 都跳过；改写前把 MappedStatement id 放进线程上下文，供共享目录判断。
- `TenantLineSqlHandler`：普通表补 `tenant_id = 当前租户`；缺上下文/0/负数抛
  `MybatisPlusException`；D 类 4 表与 `tenants` 不注入；B 类 4 表只有
  `SharedCatalogStatements`（8 条：models/skills 的 selectOne/selectList、mcp_services 四条）
  跳过等值注入；INSERT 已显式写 `tenant_id` 时不再加列。
- 插件链：TenantLine → 分页 → 全表防护 → 租户探测 → 软删探测。
- 配置：`ragagent.persistence.tenant-line=off|auto`，**默认 off**。

**为什么默认 off**

开启后任何缺 `TenantContext` 的普通查询都会抛错（这是设计要求）。IM 调度、部分后台线程
仍有用例手写条件且未建系统通道，直接开启会让运行时炸；按方案 §12，逐域删条件（PR 5+）
时逐域打开，并在该域补真 PG 用例。

**验证**

- `TenantLineInterceptorTest` 10/10：SELECT/COUNT、JOIN 双别名、UNION/CTE、INSERT 缺列与
  已含列、UPDATE/DELETE、D 类、共享目录跳过、system 不改写、缺上下文抛错、解析失败
  fail-loud。
- 装配顺序：off 档 4 个（分页在首）；auto 档 5 个（TenantLine 在首）。
- 全量 verify 与守卫读数见 HANDOFF §12；金片未动。

## 13. PR 4.5：TenantLine 启用前置（2026-11-26）

开启 TenantLine 的审计暴露 73 个测试类缺上下文，其中启动/调度路径会在应用就绪阶段直接抛错。
本批补齐这些路径后，主配置默认 `auto`，H2 测试 profile 显式 `"off"`：

| 路径 | 处理 |
|---|---|
| IM 渠道拉起 | `ImChannelRepository.listEnabled` 系统通道（跨租户发现）；每个渠道用自身 `tenantId` 建 `TenantScope` 再 `startChannel` |
| wiki 重放 | `distinctIngestScopeIds` 系统通道；反查租户用 `TenantSystemScope`；入队按 KB 租户 `TenantScope` |
| 过期临时附件 | `listExpired` 系统通道；逐行删除按行租户 `TenantScope` |
| 原有启动恢复/清理 | PR 2 已建通道（`StartupTaskRecovery`、`KnowledgeStartupRecovery`、`HousekeepingService`、`BuiltinModelsReconciler`、数据源/同步日志发现） |

**踩到的真实缺陷**：YAML 1.1 把未加引号的 `off` 解析为布尔 `false`，原先“值不是 off 就开启”
的判断会让测试 profile 也开启插件；现改为只认字面量 `auto`，且配置值统一加引号。

**验证**

- `TenantLineStartupSmokeTest`：`tenant-line=auto` 下完整 Spring 上下文加载成功，插件链首位为
  `TenantLineInterceptor`。
- 抽样（审计/仓储/守卫）30/30；全量 verify 与守卫读数见 HANDOFF §12。
- 仍未覆盖：真实 PG 上 MyBatis + TenantLine + RLS 的端到端用例（随 PR 5 第一域补）。

## 14. PR 5a：逐域删条件的验证底座（2026-11-26）

**为什么先做底座**：删掉手写条件后，H2 用例（`tenant-line` off）既不能复现注入、也过不了
`TenantFilterGuard`，因此删条件必须由真 PG 整机用例守。

`TenantLinePostgresCoexistenceTest`：

- `@DynamicPropertySource` 建独立库 `ragagent_tenantline_it`，Flyway 直接跑
  `migrations/versioned`（与生产同链），datasource 指向临时库；
- 完整 Spring 上下文 + `tenant-line=auto` + 租户感知 DataSource；
- 用 `KnowledgeBaseRepository` 验证：A 只见 A、按 B 的 id 查为空、切到 B 只见 B；
- 库不可达直接失败，不用 Assumptions；只允许本机库。

**顺带修掉的共存缺陷**：`TenantFilterGuard` 原先在 system 作用域仍按“SELECT 必须含 tenant_id”
拦截，而系统通道的 SQL 本就不带租户谓词（如内置模型 reconciler 的
`ModelMapper.selectById`）——TenantLine 开启后会被自己的守卫打死。现在 system 作用域直接放行，
并补了守卫用例。

**下一步（PR 5b）**：knowledge + wiki 逐条删除重复 `tenant_id` 谓词与冗余参数，删除后用本类
的 PG 用例断言 A/B 隔离；H2 继续 `tenant-line: off`（不模拟插件）。

## 15. 其余域的删条件判定（2026-11-26）

判据三条（按优先级）：

1. **语句在 `SharedCatalogStatements`**：TenantLine 跳过注入 → 手写条件是唯一隔离，**必须保留**；
2. **租户来自实体/入参而非环境**（`entity.getTenantId()`、显式 `tenantId` 参数，且调用面含认证前、后台、跨租户管理）：显式租户是权威，**保留**；
3. **租户恒等于环境上下文**（`TenantIds`/`requireTenantId()`，HTTP 请求内）：可删，靠 TenantLine + RLS。

| 域 | SQL 谓词（shared/read/write） | ambient vs 实体租户（近似指标） | 判定 |
|---|---|---|---|
| memory | 0/36/33 | 全显式 `MemoryScope` | **保留**：显式 scope 可能 ≠ 环境租户（跨租户删除保护依赖它） |
| mcp | 6/5/8 | 部分 ambient | **保留**：4 条共享目录读被插件跳过；私有表走 MCP 执行/OAuth 刷新（含后台） |
| channel | 0/8/5 | 4 ambient / 32 实体 | **保留**：IM 调度、Embed 渠道用显式租户 |
| customer | 0/4/3 | 1 / 0 | **保留**：`findActive` 在认证前（无上下文），C 端路径 |
| agentmanagement | 0/6/1 | 11 / 5 | **保留**：按 `(id, tenant)` 的显式查询是 403/404 分歧前提 |
| auth | 0/2/2（另 11 wrapper） | 7 / 71 | **保留**：D 类系统通道 + 平台 Key 管理 |
| knowledge（剩余） | 0/7/2（另 15 wrapper） | 58 / 155 | **读侧已收口**；剩 tag 写路径与端口适配，**保留** |
| model | 0/2/0（另 5 wrapper） | 5 / 7 | **保留**：用量报表按实体租户 |
| favorite / websearch / vectorstore | 0/6/4 | ambient 少 | **保留**：管理面显式租户 |
| session | 已转换 10 方法 | — | **已完成**；剩余 mapper 读属 embed/admin，保留 |

**结论**：批量删条件在 knowledge/session 的环境租户路径上已完成；其余域的错误不在"重复"，而在**租户是显式权威**。继续删会同时破坏两件事：跨租户管理路径的可达性、共享目录的内置可见性。

**遗留风险（需单独立项）**：`tenant-line=auto` 下，显式租户查询会被再叠一层 `tenant_id = 环境租户`；当两者不等（跨租户管理、平台 Key、Embed 渠道）时会静默查空。H2 用例（插件 off）测不出，需要"显式租户 ≠ 上下文"路径清单 + 真 PG 用例，或在生产默认回到 `off`。
