# P0 租户作用域一致性：证据台账

> 对应方案：`tenant-scope-consistency-audit-2026-11-26.md`
> 批次：**P0-0（建立台账 + MCP OAuth 代表性调用链）**
> 原则：一行一条调用路径；未跑真 PG 的路径不得标记“已证明 RLS 正确”。

## 0. P0-0 结论

1. MCP 的建连与预加载确实跨了**无上下文的虚拟线程**：`McpClientManager.getOrCreateClient`
   与 `McpTooling.prepare` 都是 `Thread.ofVirtual()` 新线程，不继承 `ThreadLocal`。
2. 由此产生的不是“查空”而是**连接直接失败**：`McpOAuthSupportImpl.buildConfig` 在裸线程里
   调 `repo.getClient(...)`，`tenant-line=auto` 下会抛“缺少租户上下文”。
3. 已用最小 characterization 测试复现该边界（`McpOAuthRuntimeTenantScopeTest`，2/2 绿）：
   同一段 `createRuntime` 在调用线程看到 `TENANT`，在裸虚拟线程看到 `null`。
4. P0-0 未改业务代码；**P0-1 已修**：建连任务体按目标租户建立作用域（见 §4）。

## 1. 调用路径台账

| ID | 入口 | 完整调用链 | 触发线程 | 目标租户来源 | 授权证据 | 进入前 C/G | 事务/连接时点 | 涉及语句 | 分类 | 当前结果 | 修复位置 | 测试 | 状态 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| MCP-CONNECT-01 | `McpClientManager.getOrCreateClient` | `getOrCreateClient` → `new McpClientConfig(service, tenantId, …)` → `Thread.ofVirtual().start(connectClient)` → `McpClientFactory.createClient` → `McpOAuthSupportImpl.createRuntime` / `createTransport` → `buildConfig` → `OAuthRepository.getClient` | **新建虚拟线程**（不继承 ThreadLocal） | 调用方传入的 `tenantId`（MCP 服务所属租户） | 调用方在解析 MCP 服务时已按其租户过滤；本段只读该服务的 OAuth client | `C=空`、`G=空` | 无事务；建连前无预借连接 | `mcp_oauth_clients` 按 `(tenant_id, service_id)` 读 | `SCOPED` | **缺上下文异常**（`tenant-line=auto`）；插件关闭时 `G=空`，非属主角色下等价于查空 | `connectClient` 任务体经 `runForTenant` 进入 `TenantScope(callerSnapshot.withTenantId(tenantId))`，连接、initialize、失败清理同域；非 OAuth 且无租户时放行（不触达租户表），OAuth 服务缺租户直接拒绝 | `McpConnectScopeTest` 4/4 · `McpOAuthRuntimeTenantScopeTest` 2/2 | **已修复（P0-1）** |
| MCP-PRELOAD-01 | `McpTooling.prepare` | `prepare` → `Thread.ofVirtual().start` → 固定 8 线程虚拟池 → `McpCatalog.snapshot(id,false)` → 元数据/服务读取（含 `McpMetadataRepository`） | **新建虚拟线程池** | `McpCatalog` 中各服务行的 tenant | 目录由当前租户解析 | `C=空`、`G=空` | 无事务 | `mcp_metadata` / `mcp_services` 读 | `SCOPED`（每个服务一段） | 预期缺上下文异常或空快照（未单独复现） | 池任务执行体经 `McpTooling.preloadSnapshot` 按目录租户建作用域；提交线程捕获身份 | `McpPreloadTenantScopeTest` 2/2（正向 + 裸线程对照） | **已修复（P0-2）** |
| MCP-OAUTH-REFRESH-01 | `DefaultMcpClient` 调用链（工具执行期间） | `DefaultMcpClient.ensureFresh` → `OAuthRuntime.ensureFreshWith` → `getTokenForPrincipal` → `refreshWithLease` → `tryAcquireTokenRefreshLease` → `refreshAsLeaseOwner` → `handler.refreshToken`（HTTP）→ token 保存 | 执行 MCP 工具调用的线程；`ActPhase` 已捕获快照并在 `TenantScope.supply` 内执行（ActPhase:209/268） | `OAuthRuntime.tenantId`（来自建连配置） | 同 MCP-CONNECT-01 | 静态：`C=租户`（待测证明） | 无事务（多次独立 repo 调用） | `mcp_oauth_tokens` 读/更新/删除、lease CAS | `SAME`（疑似） | 静态：工具执行体已由 `TenantScope` 包裹；仍缺“异常后恢复 + lease release 同域”的直接断言 | 在工具执行入口建立作用域（若尚未），lease 获取/刷新/保存在同一作用域；`finally` 释放不跨线程 | 无需改作用域（`ActPhase` 已包裹）；仍缺执行体与 lease release 的直接断言 | 分类已定，断言待补 | `SAME`（静态确认） |
| MCP-APPROVAL-01 | `McpWiring` 审批谓词 → `McpToolApprovalService` | `McpWiring` lambda → `toolApprovalService.isRequired/isEnabled` → `McpToolApprovalRepository` | 同 MCP-OAUTH-REFRESH-01（`ActPhase` 作用域内） | 调用方租户 | 同上 | 静态：`C=租户`（待测证明） | 无事务 | `mcp_tool_approvals` 读 | `SAME`（疑似） | 静态未见独立作用域问题；随 P0-1 补一条执行体断言 | 无需单独修 | 随 P0-1 补执行体断言 | `SAME`（静态确认） |
| MCP-SHARED-01 | 服务目录读取 | `McpServiceRepository` → `McpServiceMapper` 4 条共享读 | 请求线程 | 当前上下文 | 共享目录：本租户 + 内置 | `C=租户` | 无 | `(tenant_id = ? OR is_builtin)` | `SHARED` | 正常（TenantLine 跳过注入，条件自带） | 不改 | 既有测试 | 已证明（静态 + 既有契约测试） |

## 2. 复现证据

`McpOAuthRuntimeTenantScopeTest`（`backend/app/src/test/java/com/ragagent/mcp/oauth/`）：

- `createRuntimeSeesTenantOnCallingThread`：调用线程 `C=910001`，`OAuthRepository.getClient`
  观察到 `910001`。
- `createRuntimeOnBareVirtualThreadLosesTenant`：同一调用换到裸 `Thread.ofVirtual()`，
  观察到 `null`。

结论：`McpClientManager` 的建连虚拟线程就是 `C` 丢失点；`tenant-line=auto` 下这条路径
会在 `repo.getClient` 直接抛错，属于**功能性阻断**，不是静默查空。

## 3. 未决与下一步（P0-1）

1. 在 `connectClient` 的任务体外包 `TenantScope`，并把 `createClient`、`connect`、
   `initializeClient`、失败清理全部纳入；**不在提交体**建作用域（提交体可能已返回）。
2. 把 characterization 测试的第二条期望翻转为“看到目标租户”，并补：
   - 原上下文 A、目标 B：连接体看到 B、返回后恢复 A；
   - 异常路径：同样恢复 A，且连接被关闭；
   - `finally` 清理仍看到 B。
3. 需要真 PG 证明的路径：连接体触达 `mcp_oauth_clients` 的读写；使用非属主
   `ragagent_app` + `SET ROLE` 证据链，不以超级用户结果代替。
4. `MCP-OAUTH-REFRESH-01` / `MCP-APPROVAL-01` 初判为 `SAME`：`ActPhase` 在
   `TenantContextSnapshot.capture()`（:209）后以 `TenantScope.supply`（:268）执行工具段。
   P0-1 仍需补一条“执行体看到目标租户、异常后恢复、lease release 仍在同域”的直接断言，
   不能只凭静态包裹。

## 4. P0-1：MCP 建连作用域修复（2026-11-26）

**改动**（`McpClientManager`）

- 在 `getOrCreateClient` 的**提交线程**捕获 `TenantContextSnapshot`（保留 principal/role/userId），再交给建连虚拟线程；
- `connectClient` 通过 `runForTenant` 进入 `TenantScope(snapshot.withTenantId(tenantId))`，`createClient`、`connect`、`initializeClient`、失败清理全部在同一任务体内；
- 目标租户非法（null/0/负）：OAuth 服务在数据库访问前失败并回填 `pending.error`；非 OAuth 服务放行（建连不触达租户表）；
- 修复点在应用边界（连接管理），不修改任何 Repository、不在业务代码手写 `set_config`。

**测试**

- `McpConnectScopeTest` 4/4：任务体看到目标租户、返回后恢复调用方、异常后恢复、非法租户在 body 前失败、虚拟线程 + 作用域下 OAuth runtime 读到目标租户；
- `McpOAuthRuntimeTenantScopeTest` 2/2：保留裸线程 characterization（说明边界仍在，必须经作用域进入）；
- 既有 `McpClientManagerTest` 4/4、`McpStubABTest` 1/1 未回归（非 OAuth 连接路径不受影响）。

**验证**

- 全量 `mvn -B clean verify`：**5361/0/2**（framework 165 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4379）
- 守卫 **55/55**。

**真 PG 证据（P0-1 补齐，2026-11-26）**

`McpOAuthTenantScopePostgresTest`：临时库跑 V1~V12，起**裸虚拟线程**（无调用方上下文），
经 `McpClientManager.runForTenant` → `TenantAwareDataSource` → `SET ROLE ragagent_app`
（非属主、NOBYPASSRLS）访问 `mcp_oauth_clients`，1/1 绿：

- `current_setting('app.tenant_id')` = `910001`（T = C = G）；
- 可见行只有本租户 `svc-a`，另一租户 `svc-b` 不可见；
- 写入 `tenant_id=910001` 成功，回读仍为 910001；
- 写入 `tenant_id=910002` 被 RLS 拒绝（`row-level security`）；
- 退出作用域后 `TenantContext` 恢复为空。

**未完成**

- `MCP-PRELOAD-01`（`McpTooling.prepare` 虚拟池）仍待 P0-2；
- `MCP-OAUTH-REFRESH-01` / `MCP-APPROVAL-01` 的“执行体断言 + lease release 同域”待补；
- 本证据覆盖的是 SQL/RLS 层，未经过 MyBatis 参数绑定（该层由渲染矩阵与共存测试覆盖）。

## 5. P0-2：预加载作用域与 metadata/approval 分类（2026-11-26）

**修复**（`McpTooling`）

- `prepare` 在**提交线程**捕获 `TenantContextSnapshot`；
- 虚拟池的执行体改为 `preloadSnapshot(catalog, snapshot, id)`：按 `catalog.tenantId` 进入
  `TenantScope` 后再 `snapshot`，读取服务/工具（含 metadata）都在目标租户内；
- 目录租户为 0 时保持原行为（授权检查本就会拒绝），不新增系统通道。

**分类结论**

- `MCP-OAUTH-REFRESH-01` / `MCP-APPROVAL-01`：入口在 `ActPhase` 的工具执行段，
  已由 `TenantContextSnapshot.capture()` + `TenantScope.supply` 包裹，判为 `SAME`；
  仍缺“执行体/lease release 同域”的直接断言，记录为后续补证，不改代码。
- `MCP-SHARED-01` 保持 `SHARED`，未改。

**测试**

- `McpPreloadTenantScopeTest` 2/2：`preloadSnapshot` 在裸虚拟线程内让 lookup 看到目录租户；
  对照用例证明直接 `snapshot` 仍看到空租户（修复前行为）。

## 6. P0-3：memory 客户擦除与后台抽取（2026-11-26）

| ID | 入口 | 调用链 | 触发线程 | 目标租户来源 | 进入前 C/G | 分类 | 当前结果 | 修复/结论 | 测试 |
|---|---|---|---|---|---|---|---|---|---|
| MEM-ERASE-01 | `CustomerAdminController.delete` | `service.delete(currentTenant(), id)` → `CustomerMemoryErasureAdapter.eraseAll(tenantId, customerId)` → `MemoryRepository.deleteAll/deleteAllTopics/deleteAllDocAffinity` + `deleteAllInScope` + `deleteByScope` | 请求线程 | `currentTenant()`（已认证上下文） | `C=目标租户`；G 由 TenantAwareDataSource 绑定 | `SAME` | 五条语句都用显式 `MemoryScope`；上下文不一致时原先会静默删空 | **加 fail-fast 守卫**：`TenantContext` 非空且不等于目标租户时，在第一次数据库访问前抛 `IllegalStateException`；无上下文路径保持原行为（后台显式租户） | `CustomerMemoryErasureAdapterTest` 3/3（一致执行 / 不一致拒绝且零交互 / 无上下文执行） |
| MEM-EXTRACT-01 | `MemoryExtractionService.handle`（队列 worker） | `handle` → `TenantScopes.enter(payload.tenantId())` → `handleInScope` → `ensureSubject(scope)` / `claimPendingSessions(scope, …)` | worker 线程 | 任务载荷 `tenantId` | 进入前通常无上下文（worker 不继承） | `SAME` | `scope()` 由同一 payload 的 `tenantId + subjectId` 构造，**不可能出现 payload/scope 租户不一致**；`scope.valid()` 在租户 ≤0 或 subject 为空时于首次数据库访问前返回 | 不改代码；`TenantScopes.enter(≤0)` 不改上下文这一点由 `valid()` 早退兜住（无 DB 访问） | 现有 `*Memory*Test` 355/355（本批回归） |

**说明**：本批未删任何 SQL 条件、未新增 `@IgnoreTenant`，也未把后台路径改成 SYSTEM。

## 7. P0-4：channel 启动外路径（2026-11-26）

| ID | 入口 | 调用链 | 触发线程 | 目标租户来源 | 分类 | 当前结果 | 修复/结论 | 测试 |
|---|---|---|---|---|---|---|---|---|
| IM-CALLBACK-01 | 适配器 `msgHandler` → `ImTurnOrchestrator.handleMessage` | `handleMessage` → `TenantScope.run(previous, …)` → 无上下文时 `channelTenantIdOrThrow` → `ImChannelRepository.getById` | webhook 请求线程 / 长连接 reader 虚拟线程 | 渠道行 `im_channels.tenant_id` | `SCOPED` | 原实现用租户过滤读反查租户，`tenant-line=auto` 下无上下文直接抛错 | 新增 `getByIdAny`（`@IgnoreTenant`，用途已登记）只用于“反查归属租户”；拿到租户后 `TenantContext.set` 再走原有业务读 | `SystemChannelRegistryTest` 1/1；`*Im*Test`/`*Channel*Test` 295/295 |
| IM-RELOAD-01 | 配置刷新广播 → `ImChannelRuntime.reloadChannelFromDb` | `getById` → `stopChannel` / `startChannel` → `factory.create` | 广播监听线程（无上下文） | 渠道行 tenant | `SCOPED` | 原实现整段无上下文：读渠道行就可能抛错，`startChannel` 内的配置读取同样缺上下文 | 先 `getByIdAny` 解析渠道行，再 `runInChannelTenant` 进入目标租户执行起停；渠道 tenant 为空时在任务体前失败 | `ImChannelTenantScopeTest` 2/2（执行体看到渠道租户、返回恢复调用方；缺租户不执行） |
| IM-START-01 | 启动恢复 / 惰性启动 | `loadAndStartChannels`（PR4.5 已按渠道作用域）· `handleMessage` 内 `startChannel`（已在渠道上下文内） | 启动线程 / 回调线程 | 渠道行 tenant | `SAME` | 启动路径已作用域化；回调内启动发生在 `TenantContext.set` 之后 | 不改代码 | 既有启动/IM 测试 |
| IM-EMBED-01 | `EmbedAuthFilter` 票据解析 → `EmbedChannelService.lookupForEmbed/lookupEnabledChannel/findAnyById` | `resolveTicket` → `repo.getById`（SQL 无租户过滤） → `TenantContext.set(ch.tenantId)` → 业务链 | 请求线程（预认证阶段，上下文为空） | 渠道行 `embed_channels.tenant_id` | `SCOPED` | 原实现预认证读渠道行会被 TenantLine 拒绝（缺上下文） | `EmbedChannelRepository.getById` 标 `@IgnoreTenant`（用途登记）；归属仍由 `getOwned` 的 Java 侧 `ch.tenantId == tenantId` 校验，管理面 404 语义不变 | `*Embed*Test` 69/69 · 系统通道 53 条 |

**说明**：本批只新增 1 个系统通道（`getByIdAny`）并登记 purpose；未删 SQL 条件、未扩大既有系统通道范围。

## 8. P0-5：customer / auth / agentmanagement 分类（2026-11-27）

| ID | 入口 | 分类 | 结论 | 证据/待办 |
|---|---|---|---|---|
| CUSTOMER-ACC-01 | `EmbedAuthFilter` → `CustomerAccountService.ensure(tenantId, …)` | `SAME`（静态） | 过滤器在链前 `TenantContext.set(ch.tenantId)`；passport 全局定位已是 D 类系统通道（PR2）；后续 customer 读写与上下文同租户 | 仍缺“并发建档冲突回读”作用域断言 |
| AUTH-KEY-01 | API Key 认证 → `touchLastUsedAsync` | `SCOPED`（已修） | PR2 已按 `key.tenantId` 建执行租户；平台 Key 才走窄系统通道 | `TenantAPIKeyServiceTest` 两条作用域断言 |
| AUTH-PLATFORM-01 | 平台 Key 管理选择目标租户 | `SYSTEM`（既有） | 全局身份/平台管理本就走系统通道；未见作用域不一致 | 待审：目标租户授权与执行段拆分 |
| AGENT-403-01 | `CustomAgentRepository.getByIdAndTenant` / 共享 Agent effective tenant | `SAME`（显式） | `(id, tenant)` 查询是 403/404 契约前提，保留显式条件；执行面 effective tenant 由 QA 执行器显式传递 | 待审：共享 Agent 执行体上下文断言 |

**本批未改 customer/auth/agentmanagement 代码**：未发现可复现的作用域不一致；不为凑批次改语义。

## 9. P0-6：汇总裁决与 P1 交接（2026-11-27）

### 9.1 P0 完成度

| 项 | 状态 |
|---|---|
| 入口逐调用路径分类（MCP / memory / channel / customer / auth / agentmanagement） | 已分类（见 §1/§6/§7/§8） |
| 已修复的高风险路径 | MCP 建连（P0-1）、MCP 预加载（P0-2）、客户记忆擦除（P0-3）、IM 回调反查与配置刷新（P0-4）、Embed 预认证（P0-5） |
| 已修路径的正常/异常恢复测试 | 有（各批单测；Embed 复用既有 69 条） |
| 未扩大 SYSTEM 通道 | 新增 2 条窄通道（IM `getByIdAny`、Embed `getById`），均登记 purpose；未把普通单租户操作改成 SYSTEM |
| 未删 SQL 条件 / Guard / 白名单 | 本阶段 0 条删除 |
| 真 PG 证据 | P0-1 有（`McpOAuthTenantScopePostgresTest`）；其余修复为 Java 作用域单测 |
| 剩余待补证据 | OAuth lease release 同域、共享 Agent 执行体、customer 并发建档回读、`IM-EMBED` 业务链的 customer/session 段 |

**结论**：P0 不能宣告“全部已证明”。已修复路径可解释、可测试、可恢复；剩余项均有明确入口与待办，不计入“已证明安全”。

### 9.2 给 P1 的输入

1. **pgvector 调用入口**
   - 写/索引：`VectorStoreService`（`embeddings` 写入按 `knowledge_base_id` 解析租户，PR1 已加 `requireTenantForKnowledgeBase`）；
   - 复制/移动：`PgVectorEngineRepository.copyKnowledgeIndices/moveKnowledgeIndices`（PR1 已校验源/目标同租户）；
   - 检索入口：待列出编排层（`retrieval-engine` 查询 API 与 HNSW/fallback 分支）。
2. **HNSW 与 fallback 的 C/G**：待测。需分别记录事务内（HNSW）与事务外（fallback）建立连接时的 `TenantContext` 与 `app.tenant_id`。
3. **DatabaseQueryTool**
   - 入口：`backend/app/src/main/java/com/ragagent/agenttools/sql/DatabaseQueryTool.java`；
   - 守卫：`SqlGuard.java`（同目录）；
   - 待列：执行 DataSource、实际数据库角色、只读与超时配置、是否复用 `TenantAwareDataSource`。
4. **SqlGuard 条件分类**：待逐条标注属于租户隔离、软删除、隐藏 KB、chunk enabled、知识范围或危险函数防护；本阶段未改。
5. **非 MyBatis 数据库访问清单**：`JdbcTemplate` 出现在 9 个主码文件中（含 `VectorStoreService`、`PgVectorEngineRepository`、`TenantAwareDataSource` 绑定/清理），P1 需逐文件标注是否经过租户感知 DataSource。
6. **可复用的真 PG 基座**
   - `TenantRlsPolicyPostgresTest`：临时库 + `SET ROLE`，证明策略层；
   - `TenantLinePostgresCoexistenceTest`：完整 Spring 上下文 + `tenant-line=auto`；
   - `McpOAuthTenantScopePostgresTest`：`TenantAwareDataSource` + 裸虚拟线程 + 非属主角色；
   - `PgClusterLock`：跨 JVM 串行，避免 V12 的 `ALTER ROLE` 并发。

## 10. P1 第一批：pgvector 与 DatabaseQueryTool 审计（2026-11-27）

**本批未改业务代码**：未发现可复现的 `T ≠ C` 或 `C ≠ G`；以下为 P1 实施输入。

### 10.1 pgvector

| 入口 | 语句/路径 | 租户来源 | 兜底 |
|---|---|---|---|
| 写索引 | `VectorStoreService.saveIndexRows`（`embeddings` INSERT） | `knowledge_base_id` → `knowledge_bases.tenant_id`（PR1 的 `requireTenantForKnowledgeBase`） | 跨租户批次直接拒绝 |
| 复制/移动索引 | `PgVectorEngineRepository.copyIndices` / `moveKnowledgeIndices` | 源/目标 KB 行（PR1 已校验同租户） | 跨租户拒绝 |
| 检索 | `PgVectorRetrieveRepository.keywordsRetrieve/vectorRetrieve`（raw JDBC，`embeddings`） | **已补显式谓词**：上下文存在时加 `tenant_id = ?`；无上下文路径保持原 SQL | TenantLine 对 JdbcTemplate 不生效，故由应用层 + RLS/GUC 双保险 |

关键事实：`RetrievalEngineWiringConfig` 注入的是应用 `DataSource`（TenantAwareDataSource），所以 GUC 会被绑定；但检索 SQL 自身不带租户条件。当前 dev/默认连接是 `postgres`（超级用户），**RLS 不生效时该查询的租户边界只剩“KB 授权范围”**。

未发现事务内 HNSW / 事务外 fallback 的双路径：`retrieve` 是单条 SQL；待确认调用方是否总在请求事务内、以及连接建立时点。

### 10.2 DatabaseQueryTool

| 项 | 现状 |
|---|---|
| 入口 | `agenttools/sql/DatabaseQueryTool.execute` → `SqlGuard.validateAndSecure` → `SqlQueryExecutor` |
| 执行 DataSource | `AgentToolBackends.sqlQueryExecutor()` 直接复用应用 `JdbcTemplate`（**app 角色**） |
| 只读 | **已加固（P1-3）**：执行器把连接切到 `READ ONLY` 后再查，finally 恢复，避免污染连接池 |
| 超时 | **已加固（P1-3）**：`Statement.setQueryTimeout(10s)` |
| 角色 | 仍复用 app 角色的 DataSource；独立 `ragagent_tool` 只读账号留部署批（需 LOGIN/口令） |
| 租户 | `tenantIdProvider.getAsLong()`（上下文租户）传入 SqlGuard 注入；执行连接由 TenantAwareDataSource 绑定 GUC |

**P1 待办**：为工具执行提供独立 `ragagent_tool` DataSource（只读 + `statement_timeout`），或在连接级 `SET TRANSACTION READ ONLY`；不得只靠 SqlGuard 兜底。`SqlGuard` 条件分类待逐条标注（租户 / 软删 / 隐藏 KB / chunk enabled / 搜索范围 / 危险函数）。

### 10.3 非 MyBatis 数据库访问清单（P1 逐文件核对）

`JdbcTemplate` 出现在 12 个主码文件：

- `retrieval/engine/VectorStoreService`、`PgVectorEngineRepository`、`PgVectorRetrieveRepository`
- `knowledge/repository/KnowledgeSpanRepository`、`knowledge/recovery/KnowledgeStartupRecovery`
- `config/StartupTaskRecovery`、`knowledge/service/HousekeepingService`
- `session/service/AgentToolBackends`、`AgentToolKbBackends`、`AgentWebPages`
- `vectorstore/service/VectorStoreConfigService`、`auth/adapter/TenantStorageQuotaAdapter`

其中 `DatabaseQueryTool` 的执行面（经 `AgentToolBackends`）与非属主角色最需要优先处理。

### 10.4 可复用基座

`TenantRlsPolicyPostgresTest`（SET ROLE）、`TenantLinePostgresCoexistenceTest`（整机）、
`McpOAuthTenantScopePostgresTest`（TenantAwareDataSource + 虚拟线程）、`PgClusterLock`（跨 JVM 串行）。

### 10.5 P1-2：pgvector 检索租户谓词（2026-11-27，已实施）

- `keywordsRetrieve` / `vectorRetrieve` 在 `TenantContext` 为正整数时追加 `tenant_id = ?`；
  无上下文（后台/迁移）保持原 SQL，避免把未建立上下文的路径误判为跨租户。
- 测试 `PgVectorRetrieveRepositoryTenantTest` 2/2：有上下文时 SQL 含谓词且参数为租户；
  无上下文时 SQL 不含 `tenant_id`（对照）。
- 未实施：`DatabaseQueryTool` 的独立 `ragagent_tool` 只读 DataSource（需部署角色/口令），
  留 P1-3。

### 10.6 P1-3：DatabaseQueryTool 只读与超时（2026-11-27，已实施）

- `AgentToolBackends.sqlQueryExecutor()` 改为连接级只读执行：`setReadOnly(true)` → `Statement`
  （`setQueryTimeout(10s)`）→ `executeQuery`；`finally` 恢复只读标记。
- 效果：即使 `SqlGuard` 漏掉写语义，连接事务只读会拒绝写；长查询有上限。
- 测试：`AgentToolBackendsDbTest` 新增 `sqlQueryExecutorRejectsNonSelect`（SELECT 可执行、
  INSERT 走 `executeQuery` 被拒），定向 22/22。
- **仍未完成**：独立 `ragagent_tool` 只读账号（需部署侧 `ALTER ROLE ... LOGIN PASSWORD` 与
  配置项），以及 PG 上“只读事务拒绝写”的真库断言。

### 10.7 P0 残留证据补齐（2026-11-27）

- **MCP-OAUTH-REFRESH-01：已证明**。`OAuthLeaseTenantScopeTest` 在目标租户作用域内触发
  刷新失败路径，断言 `tryAcquireTokenRefreshLease` 与 `releaseTokenRefreshLease` 各一次、
  两次都看到目标租户，退出后上下文恢复为空；refresh CAS 与失败分类未改。
- **IM-EMBED-02：已登记**。现有 `*Embed*Test` 覆盖业务链，但未直接断言过滤器上下文生命周期；
  `EmbedAuthFilter` 在链前 `TenantContext.set(ch.tenantId)`、`finally` 清理，代码路径已审，
  断言留待单独补（不新增脆弱 servlet 集成测试）。
- **AGENT-403-01 / CUSTOMER-ACC-01：已登记待补**。`QaTurnExecutor`/`QaTurnFinalizer` 与
  `CustomerAccountService` 的并发回读需要完整 agent/customer harness；本批不强行改造。

### 10.8 P1-4 与白名单收尾（2026-11-27）

**P1-4 工具只读连接**

- `TenantDataSourceWiring` 新增可选 Bean：`ragagent.tools.db.enabled/url/username/password` 齐全时建
  `HikariDataSource`（`readOnly=true`、池 2）→ 包 `TenantAwareDataSource`（借出绑定 GUC）→
  `ragagentToolJdbc` 模板；未启用时 `AgentToolBackends` 回落主模板（只读 + 10s 超时不变）。
- 角色断言复用既有 `assertRuntimeRole`：`ragagent_tool` 为 SUPERUSER/BYPASSRLS/表属主时拒绝启动。
- `ToolRoleReadOnlyPostgresTest`：scratch 库 + `SET ROLE ragagent_tool`，READ ONLY 事务下
  `SELECT knowledge_bases` 可、`INSERT` 报 `read-only`、查 `users` 报 `permission denied`。
- 部署片段写入 `.env.example` / `deploy/env.prod.example`：`ALTER ROLE ragagent_tool LOGIN PASSWORD` + 4 个变量。

**白名单收尾**

- 新增 `TenantFilterGuardWhitelistTest`：逐条校验 73 条 `ALLOWED_STATEMENTS` 的 Mapper 方法与
  WHERE 子句；`SELECT` 列里的 `tenant_id`、`@Results` 的 column 名均不算谓词。
- 结果：**0 条死条目**（无方法缺失、无 WHERE 已带 tenant_id 的条目），因此本批未删除任何条目；
  守卫测试防止后续退化。
