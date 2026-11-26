# Ops / Support 回引与职责命名收口实施方案

> 日期：2026-11-26  
> 状态：已实施（2026-11-26，B1~B10 全批；见 §10 台账与 HANDOFF §12 OSR 行）  
> 执行者：独立实施 Agent  
> 范围：后端主码的 `Ops` / `Support` / `Helper` / `Facade` 命名，以及与这些类直接相关的 `new X(this)` 回引。  
> 本文是独立执行方案，不依赖讨论上下文。2026-11-26 已全批实施并通过终验收（测试数与守卫数见 HANDOFF §12 OSR 行）。

## 1. 目标与核心决策

### 1.1 目标

1. 优先消除“协作者只为拿父对象依赖而持有父对象”的回引，让依赖方向从代码中直接可读。
2. 用职责名替代 `Ops` / `Support` / `Helper` / `Facade`，让类的业务角色与端口语义更清楚。
3. 将控制器转发壳、真实业务服务、外部协议客户端、内部端口分别命名，不再混用同一种 `Ops` 外壳。
4. 保持 HTTP、SSE、检索、持久化、权限和错误语义不变。

### 1.2 核心决策：不是“全部回引清零”

继承 `docs/internal/plans/backend-package-restructure-2026-11-19.md` §7 与 `docs/internal/HANDOFF.md` P3 的既定结论：

- 上一轮 P3 已完成 **62 处回引 → 消 40 / 留 22**。
- Wiki 已完成 **17 处 → 消 13 / 留 4**；`WikiIngestStageContext`、`LlmWarmupState` 是已经验证的解决方案，应复用其经验，不能重复另造一套。
- 保留项主要属于父类真实业务、业务链、编排工厂、运行态共享状态、构造参数超限和“`this` 本身就是唯一依赖”。
- 本方案是**分类收口**：有明确收益的继续消；评审后确认保留的只做职责正名并记录理由；其余做低风险纯改名。

因此，最终验收是：

- **不存在未经论证的字段型回引**；
- **每个剩余回引都有分类、成员清单和保留理由**；
- **本期实施范围内的目标后缀清零**；
- 不是“全仓 `new X(this)` 清零”。

### 1.3 后缀改造与回引改造可以同域推进，但必须分开变更集

每个域按以下顺序执行：

1. **结构变更集**：消回引、搬业务方法、拆控制器或提取真实共享协作者。
2. **命名变更集**：只改类名、文件名、字段名、import、测试名和文档锚点。

两者不要混成一次不可审查的大替换。结构变更 go/no-go 不通过时，仍可完成该域的纯命名变更集，但必须登记回引保留原因。

## 2. 非目标与越界即停

本方案不做以下事项：

- 不改 REST 路径、请求/响应字段、字段顺序、错误码、错误文案、HTTP 状态、SSE 帧、事件顺序和 OpenAPI 契约。
- 不改 RAG 检索顺序、融合算法、排序、过滤、向量写入、索引谓词和召回语义。
- 不改数据库表、迁移脚本、同步游标、任务载荷和持久化 JSON。
- 不做 `@RequestBody String rawBody`、VO、Go 零值兼容、`Map<String,Object>` 的专项改造。
- 不做 RLS、Sa-Token、JobRunr、MCP 官方 SDK、agentscope、contract 解散或全量模块拆分。
- 不借改名删除真实共享层、引入一行转发 Port、制造新的 god class，或把内部类机械提升为 Spring Bean。
- 不删除六个拟停用检索引擎；其删除与否尚未拍板。
- 不顺手修正与本方案无关的历史行为。发现疑似缺陷时另记问题，不在行为保持批中修复。

## 3. 执行总原则

### 3.1 先判回引类型，再决定动法

对每个真实 `new X(this)` 创建点，列出协作者使用的父类字段数 F、方法数 M，以及父类是否反向调用协作者。

| 类型 | 判据 | 本方案处置 |
|---|---|---|
| 纯字段依赖 | 只读父对象注入的 repo / lookup / client / config，M = 0 | 改传实际窄依赖；优先轻量 `new X(realDeps...)`，不机械提升 Bean |
| 可搬迁业务方法 | 协作者调用的方法明显属于该协作者职责，搬走不破坏对外契约 | 连实现一起搬，父对象只保留必要的对外委托，消除双向调用 |
| 控制器转发壳 | 父控制器仅把端点逐行转给 `*Ops` | 将映射和方法迁入职责明确的 Controller，删除转发壳 |
| 编排 / 阶段 | 需要 6–13 个相互协作的成员，或依赖父对象上下文工厂 | 优先复用已有阶段上下文；无法保持内聚则保留并登记 |
| 运行态状态 | 使用单飞锁、缓存、线程池、预热状态等可变共享状态 | 必须共享同一状态对象；无法安全外提则保留，禁止复制状态 |
| 父类真实业务 | 调父类真实业务链，搬走会破坏接口归属或形成循环依赖 | 保留并登记，不为了形式清零制造反向依赖 |
| 参数超限 | 直接注入会使构造器超过 7 参 | 先搬方法或缩窄职责；上下文对象仅是候选，不是默认答案 |

注意：

- 方法参数、异常构造、拷贝构造和 `return new X(this)` 不能一概算字段型回引。
- 父类调用协作者、协作者又调用父类时，先解业务回环，再考虑 Bean 装配。
- 构造参数有兜底时，必须传**兜底后的字段**，例如 `new Ranking(this.config, ...)`，不能传可能为 null 的原始形参 `config`。
- 新建上下文对象必须表达真实内聚概念；不得把 8 个参数原样装进 `XxxContext` 就算完成重构。
- 构造器 / 方法超过 7 参、文件超过 600 行均受现有棘轮约束，不得通过刷新 baseline 放行新增问题。

### 3.2 命名判据

| 角色 | 推荐命名 | 示例 |
|---|---|---|
| 业务服务 | `Service` | `MemoryCatalogService` |
| HTTP 入口 | `Controller` | `AuthSessionController` |
| 外部系统调用 | `Client` / `Sender` / `Adapter` | `FeishuMediaClient` |
| 内部跨域接缝 | `Port` | `McpApprovalPort` |
| 请求解析与校验 | `Binder` / `Validator` | `WikiRequestBinder` |
| 写入、组装、解析、路由 | `Writer` / `Assembler` / `Parser` / `Router` | `WikiPageWriter` |
| 运行态组件 | `Runtime` / `Guard` / `Bridge` | `ImChannelRuntime` |

约束：

- `Port` 只用于真实接缝；不要给仅一个内部实现、无独立调用方的类再包一层 Port。
- `Adapter` 的既有跨域实现模式本批不全面重写；仅同步改名直接受影响的 `*OpsAdapter`。
- `Service` 之间正常注入不是回引，不新增“构造参数不得出现 Service”的错误守卫。
- `src/test` / `src/testFixtures` 中的 `Support` 不属于主码后缀清零对象，不为数量做机械改名。
- `KnowledgeBatchOpsService`、`TaskPendingOpsRepository`、`WikiPendingOpsCounter` 中的 `Ops` 不是目标类名后缀，本批不扩大处理。

## 4. B0：开工基线与普查

### 4.1 基线

- [x] 确认工作区状态，保留用户和其他 Agent 的未提交改动，不覆盖、不回退。
- [x] 按 `docs/internal/HANDOFF.md` 的当前环境要求运行静态闸门 `mvn -B process-test-classes`。
- [x] 运行一次全量基线 `mvn -B verify`，记录五个模块的测试数、失败数、跳过数和守卫数；不要沿用文档中的历史数字作为当前结果。
- [x] 记录 OpenAPI、契约金片、端点、Bean、跨域依赖的基线。后续 Bean 清单只允许出现已解释的 Controller / Service 名称变化，OpenAPI 与金片不得漂移。
- [x] 确认 IDE 不并发写 `target/`，避免把编译竞争误判为重构回归。

本机全量命令按 HANDOFF 当前口径执行：

```bash
cd /Users/billy/ragagent
env -u SYSTEM_AES_KEY \
  ZZ_PG_JDBC=jdbc:postgresql://localhost:15432/RagAgent \
  JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -B verify
```

### 4.2 重新普查，不使用历史混合计数

- [x] 分开统计 `src/main/java`、`src/test/java`、`src/testFixtures/java`。
- [x] 扫描顶层和嵌套的 `Ops` / `Support` / `Helper` / `Facade`，并补扫 `OpsAdapter` / `OpsPort` 复合名。
- [x] 按真实创建点扫描 `new X(this)`，逐项排除异常、拷贝构造、方法参数等误报。
- [x] 为每个协作者记录 F / M、父类是否回调、共享状态、目标名、处置和测试入口。
- [x] 扫描 `scripts/`、baseline、测试和文档中的旧类名，建立同步清单。

可使用以下只读扫描作为起点，结果仍需人工复核：

```bash
rg -n --glob '**/src/main/java/**/*.java' \
  '\b(class|interface|record)\s+\w*(Ops|Support|Helper|Facade)\b' backend
rg -n --glob '**/src/main/java/**/*.java' \
  'new\s+[A-Za-z_$][A-Za-z0-9_$]*\s*\(\s*this\s*[,)]' backend
rg -n 'MemoryCatalogOps|AuthOidcOps|EmbedChannelDelegateOps|WikiIngestRunSupport|OAuthTokenOps|RemoteApiRequestOps|HybridResultOps' \
  scripts backend docs
```

## 5. 全域分批实施

### B1：Memory——先验证共享职责外提，不直接假定“只注入 repo”

#### 类名与职责映射

| 旧名 | 新名 | 处置 |
|---|---|---|
| `MemoryCatalogOps` | `MemoryCatalogService` | go/no-go 后消回引；失败则保留并登记 |
| `MemoryInsightOps` | `MemoryInsightService` | go/no-go 后消回引；复杂业务链不得硬拆 |
| `MemoryRecallOps` | `MemoryRecallService` | 优先注入窄依赖 |
| `MemoryTranscriptOps` | `MemoryTranscriptReader` | 纯改名，现有 `MessageTranscriptPort` 不变 |

#### 实施步骤

- [x] 对 Catalog / Insight / Recall 列出全部父类成员。已知不仅是 repo：还包括 `enabledScope`、`scopeDisableReason`、`enforceCapacity`、`rebuildBlock`、`extractionModelId`、`recallSelector`、主题操作和 `touchAsync`。
- [x] 复用现有 `MemoryScopeGate`，让需要作用域判定的协作者直接依赖它；不得再建第二个作用域判定器。
- [x] 复用现有 `MemoryWritePipeline`，把容量维护、常驻块重建和写入能力直接传给需要的协作者；不得再建平行写入管线。
- [x] `recallSelector`、`extractionModelResolver`、主题解析器等已有组件按实际使用点注入。
- [x] Catalog 与 Insight 之间的真实调用可改为对 `MemoryCatalogService` 的正向依赖，但先检查是否成环。
- [x] 若 Recall 与 Insight 共用 `touchAsync`，提取单一 `MemoryUsageWriter` 并共享同一实例；不得复制虚拟线程与异常吞没逻辑。
- [x] 保留 `MemoryService` 必要的对外委托与编排，但不要求其所有 public 方法立即迁移调用方。
- [x] 若 Insight 仍需 8 个以上互相协作的成员，或搬迁导致 Catalog / Insight 循环依赖，则停止结构变更，保留回引并登记；继续完成职责命名。

#### 验证

- [x] 运行 `MemoryServiceOrchestrationTest`、`MemoryContractTest`、`MemoryHttpContractTest`、`MemoryLifecycleTest`、`MemoryExtractionServiceTest`、`MemoryRecallSelectorTest`、`MemoryWriteGateTest`、`MemoryCustomerSubjectTest`。
- [x] 核对记忆开关原因、空主体、客户 / 访客主体、异步 touch、容量维护和常驻块重建语义。
- [x] 契约金片与 OpenAPI 零漂移；无新增超过 7 参构造器。

---

### B2：Auth——控制器端点归位，会话服务正向化

#### 类名与职责映射

| 旧名 | 新名 | 处置 |
|---|---|---|
| `AuthOidcOps` | `AuthOidcController` | OIDC 映射与方法迁入新 Controller，删除 `AuthController` 转发壳 |
| `AuthSessionOps` | `AuthSessionController` | refresh / logout / switch-tenant 端点归位 |
| `UserSessionOps` | `UserSessionService` | 会话业务正向化；不默认保留 `UserService` 回引 |
| `TenantCreateOps` | `TenantCreationService` | 纯改名为创建服务 |
| `TenantCrudOps` | `TenantManagementService` | 纯改名为租户管理读写服务 |
| `TenantConfigOps` | `TenantConfigurationService` | 纯改名为租户配置服务 |
| `AuthBindingSupport` | `AuthRequestValidator` | 请求校验归位；登录响应组装移回 Controller / 既有 Assembler |
| `TenantBindSupport` | `TenantRequestValidator` | 纯工具职责正名 |
| `WsAuthSupport` | `WsAuthService` | WebSocket 鉴权服务正名 |

#### 实施步骤

- [x] 将 OIDC 与会话端点的 Spring 映射、参数注解、Swagger 注解逐字迁到对应 Controller；路由策略表只改必要的类锚点，不改路径与权限。
- [x] `resolveDefaultTenantMode` 迁入 OIDC 控制器或明确的租户配置服务，消除 `AuthOidcController → AuthController`。
- [x] `invalidParams` / `bindingError` 由对应 RequestValidator 承接，不再经父 Controller 回调。
- [x] `UserSessionService` 直接持有 JWT、成员、租户、用户查询等实际依赖；把只属于会话的 token 生成、会员视图组装、偏好更新逻辑迁来。
- [x] 调用方改注入 `UserSessionService`。若 `UserService` 的会话方法是对外契约，可暂留父类委托，但子服务不得再反向调用父类完成同一业务链。
- [x] 若迁移会破坏公开服务契约或形成循环依赖，保留 `UserService` 依赖并登记，不通过新建转发接口假装解耦。

#### 验证

- [x] 运行 `AuthContractTest`、`OidcContractTest`、`AuthRegisterContractTest`、`AuthRegisterRollbackTest`、`TenantCatalogContractTest`、`TenantMemberContractTest`、`W5aSundryRoutesContractTest`、`SystemContractTest`。
- [x] 核对 refresh 吊销顺序、切换租户、OIDC nonce / redirect、invite 注册回滚、tenant 配置秘密字段裁剪。
- [x] OpenAPI、端点清单、RBAC / API Key 路由规则、契约金片零行为漂移。

---

### B3：Channel——Embed 三面拆分，IM 与飞书按运行职责命名

#### Embed

| 旧名 | 新名 | 处置 |
|---|---|---|
| `EmbedChannelMgmtOps` | `EmbedChannelManagementController` | 管理端点迁入，删除转发 |
| `EmbedChannelPublicOps` | `EmbedChannelPublicController` | exchange / config / session 等公开端点迁入 |
| `EmbedChannelDelegateOps` | `EmbedInteractionController` | QA、消息、建议、停止、OAuth / 审批交互端点迁入 |
| `EmbedSessionOps` | `EmbedSessionCatalogPort` | 保留真实跨域端口；避开已有 `EmbedSessionPort` |
| `EmbedSessionOpsAdapter` | `EmbedSessionCatalogAdapter` | 随端口同步改名，不改既有适配模式 |
| `EmbedSsoSecretOps` | `EmbedSsoSecretService` | 纯改名，保留轮换 / 吊销 / 揭示语义 |

实施要求：

- [x] 保留 `ensureSession`、渠道停用拒绝、身份归属、游客 / 客户会话和 `suppressedIfChannelOff` 的执行顺序。
- [x] 保留 Embed 到 Session 的既有 HTTP 委托与 SSE 形态，本批不顺便做跨域 API 重设计。
- [x] 三个 Controller 的类级 `@RequestMapping`、`@Tag`、安全与响应注解完整复制，避免重复映射和 OpenAPI 分组变化。

#### IM / 渠道协议

| 旧名 | 新名 |
|---|---|
| `ImChannelRuntimeOps` | `ImChannelRuntime` |
| `ImInboundGuardOps` | `ImInboundGuard` |
| `ImKnowledgeBridgeOps` | `ImKnowledgeBridge` |
| `ImStopOps` | `ImTurnStopService` |
| `FeishuCallbackOps` | `FeishuCallbackHandler` |
| `FeishuCardStreamOps` | `FeishuCardStreamer` |
| `FeishuSendOps` | `FeishuMessageSender` |
| `FeishuMediaOps` | `FeishuMediaClient` |
| `WecomSupport` | `WecomProtocol` |

- [x] 上述 IM / Feishu 类先做纯改名；`FeishuCallbackHandler` 已持有窄依赖，不再扩大结构调整。
- [x] 对无目标后缀的 `ImStreamPipeline`、`ImQaRunner` 仍做 F / M 评审；共享 inflight、事件总线、流状态时不强拆，保留须登记。
- [x] `WecomProtocol` 本批只做静态协议工具正名，不改 URL 白名单、下载、AES 解密和内容类型判断。

#### 验证

- [x] 运行 `EmbedContractTest`、`EmbedChannelPersistenceTest`、`EmbedAccessPolicyTest`、`EmbedChatPayloadPatchTest`、`ImContractTest`、`ImFoundationContractTest`、`ImPipelineTest`、`FeishuAdapterTest`、`WecomWebhookAdapterTest`，以及改名后的 `ImTurnStopServiceTest`、`ImInboundGuardTest`。
- [x] 核对 Embed 公开 / 管理 / 交互三面、SSE、停止、客户改归、SSO 密钥轮换与飞书卡片流。
- [x] OpenAPI、端点清单、SSE 金片和渠道错误文案零漂移。

---

### B4：Knowledge / Wiki——控制器去转发，摄取链按阶段职责正名

#### Knowledge / FAQ

| 旧名 | 新名 | 处置 |
|---|---|---|
| `KnowledgeAccessHelper` | `KnowledgeAccessService` | 有 Repository 依赖的真实访问服务，纯改名 |
| `FaqValidateOps` | `FaqImportValidator` | 已注入窄依赖，纯改名 |
| `FaqBatchOps` | `FaqImportBatchService` | go/no-go 后消 `FaqImportService` 回引 |

`FaqImportBatchService` 处理原则：

- [x] 列出其对 FAQ、存储、索引、任务、finalization 的全部依赖。
- [x] 能把结果落库与批处理直接注入时正向化；不要把 10 个字段塞进无内聚的 `FaqImportContext`。
- [x] 若 finalize / markFailed 与父服务形成真实业务链，保留回引并登记，完成命名即可。

#### Wiki 控制器

| 旧名 | 新名 / 落点 | 处置 |
|---|---|---|
| `WikiPageOps` | 现有 `WikiPageController` | 页面与修订方法并入现有 Controller，删除委托壳 |
| `WikiFolderOps` | `WikiFolderController` | 文件夹与 move-page 映射迁入新 Controller |
| `WikiStatsOps` | `WikiStatsController` | index / graph / stats 映射迁入新 Controller |
| `WikiMaintenanceOps` | `WikiMaintenanceController` | 维护端点迁入新 Controller |
| `WikiRequestSupport` | `WikiRequestBinder` + `WikiErrorMapper` | 请求绑定与错误映射分别归位 |

- [x] 不要把四个 Ops 全塞回现有 `WikiPageController` 形成千行类；按页面、文件夹、统计、维护拆分。
- [x] 保持 catch-all slug、raw JSON、裸数组、单键错误、全局错误信封、键序和审计顺序不变。
- [x] `WikiRequestSupportTest` 随职责迁移为 Binder / ErrorMapper 测试，测试总数不得无声减少。

#### Wiki 摄取与页面服务

| 旧名 | 新名 | 回引处置 |
|---|---|---|
| `WikiBatchSupport` | `WikiBatchExecutor` | fan-out / tenant scope 正名；引用清理移入 ContentAssembler |
| `WikiIngestContentSupport` | `WikiContentAssembler` | 纯改名 |
| `WikiIngestEnqueueOps` | `WikiIngestEnqueuer` | 纯改名 |
| `WikiIngestQueueOps` | `WikiPendingQueue` | 纯改名 |
| `WikiIngestSettleOps` | `WikiIngestSettler` | 保持既有窄依赖 |
| `WikiIngestIndexOps` | `WikiIndexWriter` | 保持既有窄依赖 |
| `WikiIngestPageOps` | `WikiPageWriter` | 保持既有窄依赖 |
| `WikiIngestLlmSupport` | `WikiLlmAdapter` | 保持共享同一 `LlmWarmupState` |
| `WikiDedupSupport` | `WikiDedupPort` | 真实可插拔端口，仅正名 |
| `WikiIngestRunSupport` | `WikiIngestRunner` | **保留编排工厂回引** |
| `WikiPageFolderSupport` | `WikiFolderService` | 已消回引，纯改名 |
| `WikiPageRevisionOps` | `WikiPageRevisionService` | **保留父类真实业务回引** |
| `WikiPageViewsSupport` | `WikiPageViewService` | **保留父类真实业务回引** |

明确保留：

- `WikiIngestRunner` 依赖 `newWikiBatchContext` 等编排工厂能力；不得把 150 行工厂搬入所谓依赖容器。
- `WikiIngestFinalizePhase` 沿用既有编排关系；本批不改名、不强拆。
- `WikiPageRevisionService` 使用父类 `updatePage` 真实业务链。
- `WikiPageViewService` 使用父类 `getIndex` / `ingest` / `listIssues` 真实业务链。
- `WikiLlmAdapter` 必须共享同一个 `LlmWarmupState`，不能复制单飞锁或预热表。

#### Wiki 复合名同步

| 旧名 | 新名 |
|---|---|
| `WikiPageOpsPort` | `WikiPagePort` |
| `WikiPageOpsAdapter` | `WikiPageAdapter` |

这里只消除 `OpsPort` / `OpsAdapter` 的含混复合名，不改跨域接口方法和既有 Adapter 分层。

#### 验证

- [x] 运行 `FaqContractTest`、`KnowledgeContractTest`、`WikiContractTest`、`WikiHttpContractTest`、`WikiPageServiceTest`、`WikiPageRevisionServiceTest`、`WikiIngestServiceTest`、`WikiIngestBatchHandlerTest`、`WikiIngestRetryTest`、`WikiIngestDedupServiceTest`。
- [x] 核对 FAQ append / replace、Wiki 页面乐观锁、修订回退、链接修复、批次重试、pending / dead-letter、finalize 锁、LLM 预热。
- [x] OpenAPI、金片、任务 JSON、Wiki 错误响应与文件大小 / 方法长度棘轮全绿。

---

### B5：DataSource——同步属主与连接器协议客户端分开处理

#### 类名与职责映射

| 旧名 | 新名 | 处置 |
|---|---|---|
| `DataSourceItemOps` | `DataSourceItemWriter` | 纯改名，保留 KnowledgeBridge 写入语义 |
| `DataSourceSyncResultOps` | `DataSourceSyncResultService` | 纯改名 |
| `DataSourceSupport` | 拆为 `DataSourceConfigCodec`、`DataSourceSyncInitiatorResolver`、`DataSourceSyncAuditWriter` | 按静态调用簇归位，通用小函数就近内联，不新建杂物间 |
| `FeishuDriveOps` | `FeishuDriveClient` | 优先复用既有 `FeishuTransport`，消除 `FeishuClient` 回引 |
| `FeishuWikiTreeOps` | `FeishuWikiTreeClient` | 同上 |
| `NotionFetchOps` | `NotionContentFetcher` | 优先依赖既有 Notion client / HTTP 能力，不持有整个 Connector |
| `FeishuSupport` | `FeishuConfigCodec`、`FeishuContentTypeResolver`、`FeishuRequestCodec` | 纯静态函数按配置、内容类型、请求签名 / 转义归位 |
| `SyncEngine.NodeOps` | `SyncEngine.NodePort` | 嵌套端口正名 |
| `DriveConnector.DriveOps` | `DriveConnector.DriveNodeAdapter` | 嵌套实现正名 |
| `WikiConnector.WikiOps` | `WikiConnector.WikiNodeAdapter` | 嵌套实现正名 |

#### `DataSourceSyncExecutor` go/no-go

- [x] 已知其为 8 个字段 + 1 个父类方法，直接构造注入可能达到 9 参，不能按“全部直注”执行。
- [x] 先判断那 1 个父类方法是否应迁入 Executor 或一个明确下游服务。
- [x] `DataSourceSyncContext` 仅是待论证候选：只有这些字段确实共同表达一次同步的稳定上下文、不会变成参数袋时才可采用。
- [x] 若无法同时满足内聚与参数棘轮，保留现状并登记，不阻塞其他类改名。

#### 验证

- [x] 运行 `DataSourceServiceTest`、`DataSourceHttpContractTest`、`DataSourceJsonTest`、`SyncLogRepositoryTest`、`DriveConnectorTest`、`WikiConnectorTest`、`WikiConnectorStreamTest`、`FeishuSupportTest`、`NotionConnectorTest`、`NotionClientTest`。
- [x] 核对全量 / 增量同步、部分列举失败、游标、删除、失败条目、重试、审计与任务 initiator。
- [x] 同步载荷、游标 JSON、配置等价判断、分页顺序与错误文案零变化。

---

### B6：Session——RAG 插件与请求组装正名，保留真实建议共享层

| 旧名 | 新名 | 处置 |
|---|---|---|
| `PluginSearchOps` | `PluginSearchExecutor` | 已注入窄依赖，纯改名 |
| `PluginExpansionOps` | `PluginQueryExpander` | 纯改名 |
| `MergeParentOps` | `ParentChunkMerger` | 纯改名 |
| `QueryTextOps` | `QueryTextAnalyzer` | 纯改名 |
| `ReferencesSupport` | `ChatReferenceAssembler` | 引用组装正名 |
| `SearchSupport` | `SearchResultNormalizer` | 去重、重叠裁剪、评分日志正名 |
| `QaSupport` | `QaRequestAssembler` | 请求与 mention / tag scope 组装正名 |
| `Base64Support` | `DataUrlDecoder` | data URL / Base64 解码正名 |
| `QaTurnSupport` | `QaTurnSteps`；其余方法归位 | step 方法留此；`stringListOf` 入 QaRequestAssembler，上传上限入既有附件策略，无既有落点再用 `QaAttachmentPolicy` |
| `MessageSuggestionFacade` | `MessageSuggestionRequestService` | **保留共享层**，只正名 |

实施要求：

- [x] 不删除 `MessageSuggestionFacade` 对应的共享请求语义。它承载两个入口共同的状态码、body 清洗和事件记录，改名为 RequestService 后继续复用。
- [x] 不把该共享层分别复制到两个 Controller，也不为了去 Facade 后缀把所有逻辑塞回 `MessageSuggestionService`。
- [x] 对 `SessionQaResolution` 的 `buildSearchTargets` 做 go/no-go：只有能提取清晰工厂且不产生五个子协作者装配回环时才改，否则保留编排回引并登记。
- [x] 不改关键词提取、查询扩展、父块合并、引用顺序、搜索去重与 Web Search 触发条件。

验证：

- [x] 运行 `SearchRecordingTest`、`MergeRecordingTest`、`QueryUnderstandRecordingTest`、`PipelineCoreRecordingTest`、`RerankRecordingTest`、`SearchGradingTest`、`SessionQaResolutionSearchTargetsTest`、`SessionQaResolutionOverridesTest`、`MessageSuggestionGenerateTest`、`MessageSuggestionContractTest`、`KnowledgeQaContractTest`、`QaRequestBindingTest`。
- [x] 检索录制包、SSE、建议生成 / 状态、引用顺序与请求绑定零漂移。

---

### B7：MCP——OAuth 协议与工具桥接正名，管理端点去转发

| 旧名 | 新名 | 处置 |
|---|---|---|
| `McpServiceCrudOps` | `McpServiceAdminController` | 管理端点与映射归位，删除 Controller 转发壳 |
| `McpUsageInstructionsOps` | `McpUsageInstructionsGenerator` | 使用说明生成器正名，不改模型调用链 |
| `OAuthTokenOps` | `OAuthProtocolClient` | go/no-go 后消 `OAuthHandler` 回引 |
| `McpOAuthSupport` | `McpOAuthPort` | 真实 OAuth 装配端口，仅正名 |
| `McpOAuthPromptSupport` | `McpOAuthToolBridge` | 工具执行与 OAuth 提示桥接正名 |
| `McpApprovalOps` | `McpApprovalPort` | agent-engine 中的真实 Embed 审批端口，仅正名 |
| `McpApprovalOpsAdapter` | `McpApprovalAdapter` | 随端口同步改名 |

`OAuthProtocolClient` 处理原则：

- [x] 直接复用 discovery / metadata / resource URL 等已有能力，避免经 `OAuthHandler` 取方法。
- [x] `stateLock`、`expectedState` 是协议状态，不得复制；若不能共享同一状态对象，保留回引并登记。
- [x] 保持动态客户端注册、PKCE、refresh、authorization response 的错误解析和超时不掉改。
- [x] MCP 管理 Controller 拆分不得改变 raw body 绑定、SSRF 校验、审批 / OAuth 安全语义。

验证：

- [x] 运行 `OAuthHandlerTest`、`OAuthLifecycleTest`、`OAuthManagerTest`、`OAuthPrincipalTest`、`McpClientProtocolTest`、`McpClientManagerTest`、`McpContractTest`、`McpHttpContractTest`、`McpOAuthControllerTest`、`McpUsageInputTest`，以及改名后的 `McpServiceAdminControllerBindingTest`。
- [x] OpenAPI、MCP 工具列表、OAuth 状态与错误文案零漂移。

---

### B8：model-runtime——RemoteApi 按请求 / 响应 / 流 / HTTP 职责拆分

| 旧名 | 新名 |
|---|---|
| `RemoteApiRequestOps` | `RemoteApiRequestFactory` |
| `RemoteApiResponseOps` | `RemoteApiResponseParser` |
| `RemoteApiStreamOps` | `RemoteApiStreamParser` |
| `RemoteHttpOps` | `RemoteApiHttpClient` |

实施要求：

- [x] 先列出四个协作者对 `RemoteApiChat` 的 adapter、provider、modelName、apiKey、customHeaders、usage logging 等依赖。
- [x] 参数少时直接传规范化后的实际依赖；共同配置确属一个内聚整体时，可引入 package-private 的不可变 `RemoteApiClientContext`，一次性传给四个协作者。
- [x] **保持按模型配置构造的现有生命周期**，不得把上述四类改成全局 Spring 单例，不得跨租户共享 apiKey / headers / provider 状态。
- [x] `logUsage` 若外提，必须是同一配置实例的共享能力；不得改变 token usage 记录时点。
- [x] 请求默认值和 header 兜底必须使用规范化后的字段，不使用可能为 null 的构造形参。
- [x] 不改请求消息转换、thinking 清理、流式解析、HTTP 状态错误、SSRF、超时和并发控制。

验证：

- [x] 运行 `RemoteApiChatTest`、`AnthropicChatTest`、`AnthropicToolsTest`、`OllamaChatTest`、`OllamaServiceTest`、`PromptCacheTest`、`SseReaderTest`、`StreamJsonTest`。
- [x] 随后运行 model-runtime 全模块测试，核对各 provider 的请求、流、usage、错误与 tracing 录制。

---

### B9：retrieval-engine——只整理 Hybrid 与现役 ES / Milvus，冻结六引擎

#### Hybrid

| 旧名 | 新名 | 处置 |
|---|---|---|
| `HybridResultOps` | `HybridResultAssembler` | 优先直接注入 chunk / document gateway |
| `HybridStoreGroupOps` | `HybridStoreGroupRouter` | 注入 engine registry、ownership、driver 与参数构造能力 |
| `HybridFusionOps` | `HybridFusionService` | `retrieveFromStores` 归属评审后再正向化 |

- [x] `HybridResultAssembler` 是优先低风险的回引消除点。
- [x] `retrieveFromStores` 若属于 store group 编排，可连实现迁入 Router，再让 Fusion 正向调用；若会产生循环或破坏检索编排，保留并登记。
- [x] 不为了消回引新增无业务语义的函数式 Port，也不改变 store 分组、RRF、去重、FAQ 负问题、迭代检索和上下文扩展。

#### Elasticsearch / Milvus

| 旧名 | 新名 |
|---|---|
| `ElasticsearchV7SearchOps` | `ElasticsearchV7SearchClient` |
| `ElasticsearchV7WriteOps` | `ElasticsearchV7IndexWriter` |
| `ElasticsearchV8SearchOps` | `ElasticsearchV8SearchClient` |
| `ElasticsearchV8WriteOps` | `ElasticsearchV8IndexWriter` |
| `MilvusSearchOps` | `MilvusSearchClient` |
| `MilvusWriteOps` | `MilvusIndexWriter` |

- [x] 将 request client、index / collection、idField 等实际依赖显式传入。
- [x] ES 的 base condition 构造与 Milvus 的 collection 确保 / 列举能力按真实共享关系提取；不得复制查询条件或初始化状态。
- [x] 保持每个 Repository 的配置生命周期，不改成跨配置共享的单例客户端。

#### 六个拟停用引擎：本批冻结，不投入改名或消回引

| 引擎 | 冻结类 |
|---|---|
| Doris | `DorisAdminOps`、`DorisSearchOps`、`DorisWriteOps` |
| OpenSearch | `OpenSearchAdminOps`、`OpenSearchSearchOps`、`OpenSearchWriteOps` |
| Qdrant | `QdrantSearchOps`、`QdrantWriteOps` |
| Sqlite | `SqliteSearchOps`、`SqliteWriteOps` |
| TencentVectorDB | `TencentVectorDbSearchOps`、`TencentVectorDbWriteOps` |
| Weaviate | `WeaviateSearchOps`、`WeaviateWriteOps` |

- [x] 未经用户拍板，不删除、不改名、不改这些引擎的依赖与行为。
- [x] 在最终扫描中将它们作为**显式冻结例外**逐项列出；不得宣称全仓主码后缀已清零。
- [x] 若后续拍板保留某引擎，再按 `AdminClient` / `SearchClient` / `IndexWriter` 增补一批；若拍板删除，另立包含配置、API、测试和文档的删除方案。

#### 验证

- [x] 运行改名后的 `HybridResultAssemblerContextExpansionTest`、`HybridResultAssemblerMediaMetadataTest`、`HybridFusionServiceStoreRankTest`、`HybridSearchServiceStoreGroupTest`。
- [x] 运行 `ElasticsearchV7RetrieveRepositoryTest`、`ElasticsearchV8RetrieveRepositoryTest`、`MilvusRetrieveRepositoryTest`、`MilvusFilterTest`、`EngineRegistryTest`、`RetrieveEngineFactoriesTest`。
- [x] 运行 retrieval-engine 全模块测试与相关 Session 检索录制测试；召回、排序、媒体元数据、上下文扩展、租户 / KB 索引谓词零变化。

---

### B10：其余主码与嵌套类型收口

| 模块 / 域 | 旧名 | 新名 / 落点 | 说明 |
|---|---|---|---|
| agent-engine | `FileOps` | `FileChangeSummary` | 压缩过程文件变更收集器；保留路径上限和继承规则 |
| agenttools | `DocChunkSupport` | `DocChunkAssembler` | chunk 内容、图片 markdown 与元数据组装正名，嵌套接缝不改语义 |
| storage | `ProviderFileStorePort.Ops` | `ProviderFileStorePort.Store` | 嵌套操作面正名；`Resolution.ops()` 的 Java 调用点同步为 `store()` |
| storage | `ProviderFileStoreAdapter.ProviderOps` | `ProviderFileStoreAdapter.ProviderStore` | 嵌套实现同步改名 |
| framework | `ApiResultSupport` | `ApiResultMarkers` | 仅标记能力正名，不改响应外壳 |
| framework | `LangfuseTestSupport` | `framework/src/testFixtures/java/.../LangfuseTestSupport` | 从 main 移到既有 testFixtures；测试名可保留 Support |

`agentmanagement` 的 `AgentSuggestedQuestions` 虽无目标后缀，也须纳入回引台账：先列出其对 `CustomAgentService` 的 F / M；只有能迁入明确建议生成服务且不把父类业务链复制一份时才正向化，否则保留并登记。该评审不改变 `AgentSuggestionPort` 的现有跨域契约，验收运行 `AgentContractTest` 与建议生成相关测试。

实施要求：

- [x] `FileChangeSummary` 同步改名 `FileOpsTest`，保持摘要继承、read / written / edited 优先级和 50 路径上限。
- [x] `DocChunkAssembler` 的所有嵌套类型引用、跨模块 import 与 Javadoc 同步；不搬包、不改 record 形状。
- [x] `ProviderFileStorePort.Resolution` 不是 HTTP 契约的前提下才可改 accessor；先检查 Jackson / 序列化使用点，若有序列化风险则只改嵌套接口名，accessor 保留并说明。
- [x] `LangfuseTestSupport` 使用 framework 已有 testFixtures / test-jar 机制，更新 model-runtime 测试依赖，不把测试工具继续留在主产物。
- [x] 不机械改 `Engine46bStubSupport`、`RecordingSupport`、`FeishuTestSupport`、`NotionTestSupport`、`Rec46cSupport`、`RetrievalEngineTestSupport` 等测试设施。

验证：

- [x] 运行 `FileChangeSummaryTest`、`CompactorTest`、`ConversationSerializerTest`、agent-engine 全模块测试。
- [x] 运行 DocChunk 相关工具测试、`TenantFileStorageTest`、storage 测试与 `LangfuseModelDecoratorsTest`。
- [x] 检查主产物不再包含 Langfuse 测试工具，model-runtime 测试类路径仍完整。

## 6. 每批统一的守卫与 baseline 纪律

### 6.1 改名后必须搜索旧名

至少检查：

- 主码、测试、testFixtures、资源、Javadoc、`package-info`。
- `scripts/check-*.py` 与 `scripts/*.baseline.json`。
- `endpoint-inventory.json`、`bean-inventory.json`、`cross-domain-imports.json`。
- 架构索引、包图、HANDOFF 与相关计划中的有效锚点。

已知会被类名 / 路径影响的脚本和 baseline 包括但不限于：

- `check-dead-members.py`、`check-module-graph.py`、`check-json-key-case.py`；
- `check-file-size.py`、`check-method-length.py`、`check-fully-qualified-names.py`；
- `check-parameter-count.py`、`check-hygiene-budget.py`、`check-route-policy.py`；
- `check-controller-purity.py`、`check-domain-contracts.py`、`check-comment-narrative.py`；
- `check-wiring-points.py`、`check-package-cycles.py`、`check-package-size.py`、`check-port-budget.py`；
- `file-size.baseline.json`、`method-length.baseline.json`、`fully-qualified-names.baseline.json`、`parameter-count.baseline.json`、`hygiene-budget.baseline.json`、`json-key-freeze.baseline.json`、`domain-contracts.baseline.json`。

已实测存在精确旧名锚点的例子包括：

- `WikiIngestRunSupport`：file-size、method-length、json-key-freeze、check-json-key-case、domain-contracts；
- `OAuthTokenOps`、`RemoteApiRequestOps`：json-key-freeze；
- `RemoteApiRequestOps`、`HybridResultOps`、`DataSourceSyncExecutor`：method-length；
- `EmbedChannelDelegateOps`、`DataSourceSyncExecutor`：fully-qualified-names。

这些只是已知样例，不是完整清单；实施时以旧名全仓搜索为准。

### 6.2 baseline 更新规则

- 纯改名：只替换路径 / 类名锚点，保留原阈值和计数。
- 删除类：相应基线条目应减少，不得把旧类残留继续登记。
- 新增 Controller / Service：不得把新超参数、超大文件、全限定名直接加入 baseline 来放行。
- Bean 清单的变化必须能逐项解释；端点、OpenAPI 和契约金片不得因内部改名而重录出差异。
- 每批改过的守卫至少做一次受控红态探针，证明旧锚点更新后仍能拦截违规；探针结束后恢复。
- 不新增“禁止所有 `new X(this)`”的 Python 守卫；沿用 P3 决策，以人工评审台账管理合法例外。

## 7. 每批验证与提交模板

每个域均按以下顺序：

- [x] 结构变更集完成，运行该域定向测试。
- [x] 命名变更集完成，旧名搜索只剩历史文档或已登记冻结项。
- [x] 运行 `mvn -B process-test-classes`，确认静态闸门与格式。
- [x] 用 clean 后的定向测试确认测试实际执行数，防止旧 class 残影或测试名未被 `-Dtest` 命中。
- [x] 核对 OpenAPI、端点、Bean、跨域依赖、金片和测试总数。
- [x] 更新本方案对应 checkbox、保留回引台账和 `docs/internal/HANDOFF.md` 实施记录。
- [x] 最后才运行全量 `mvn -B clean verify`；不要在多个域失败后一次性排查。

定向测试可采用以下形式，并确认输出中的实际测试条数：

```bash
mvn -B -pl backend/app -am \
  -Dtest=MemoryServiceOrchestrationTest,MemoryContractTest,MemoryHttpContractTest \
  -Dsurefire.failIfNoSpecifiedTests=false clean test
```

按批次替换模块和测试类。引擎模块使用 `-pl backend/model-runtime`、`-pl backend/retrieval-engine` 或 `-pl backend/agent-engine`。

## 8. 回退条件

出现以下任一情况，暂停当前域并回退到本批起点，不把修复堆进后续域：

1. OpenAPI、端点、权限、SSE、金片或同步游标出现非预期差异。
2. 为消回引引入 Spring 循环依赖、共享锁 / 状态复制或跨租户配置共享。
3. 构造器超过 7 参、文件超过既有大小红线，且不是通过真实职责收敛解决。
4. 测试总数下降、定向测试实际执行为 0、clean 后出现旧类残影。
5. 需要修改前端、数据库、RLS、Sa-Token、JobRunr、MCP SDK 或检索算法才能继续。
6. 发现必须删除六个冻结引擎之一或改变其公开配置才能完成后缀收口。

回退只针对本批变更，不回退用户或其他 Agent 的既有工作。

## 9. 最终验收

### 9.1 结构

- [x] 所有纯字段型回引均已消除，或有明确的不能实施证据。
- [x] 每个保留回引均登记：类、F / M、分类、共享状态 / 业务链、保留理由、复评条件。
- [x] 明确保留 Wiki 的编排工厂与父类真实业务回引，不以“零 `this`”为验收。
- [x] 无新增无意义 Port、转发层、参数袋 Context、重复共享状态或 Spring 循环依赖。

### 9.2 命名

- [x] 除六个显式冻结引擎外，本期列出的主码 `*Ops`、`*Support`、`*Helper`、`*Facade` 与嵌套目标类型全部完成正名。
- [x] `EmbedSessionCatalogPort`、`McpApprovalPort`、`McpOAuthPort`、`WikiDedupPort` 等真实 Port 保留。
- [x] `MessageSuggestionRequestService` 保留两个入口共享的请求语义，没有复制或删除共享层。
- [x] 测试设施的 Support 不计入主码问题；六个冻结引擎例外逐项列出，不冒称蓝图全仓验收完成。

### 9.3 行为与质量

- [x] 全量 `mvn -B clean verify` 绿，五个模块测试数与 B0 对账，所有减少均有测试迁移解释。
- [x] `bash scripts/run-guards.sh` 全绿，守卫总数只按明确增删变化。
- [x] OpenAPI、REST / SSE 契约、金片、权限、持久化 JSON、检索与同步行为零非预期变化。
- [x] 文件大小、方法长度、参数数量、包依赖、跨域直连、JSON key 与注释锚点全部通过。
- [x] 最终记录实际命令、测试数、守卫数、保留回引清单和六个冻结引擎例外。

## 10. 保留回引台账（2026-11-26 实测回填）

| 类 | F / M | 分类 | 使用的父类成员 | 保留原因 | 复评条件 |
|---|---:|---|---|---|---|
| `WikiIngestRunner` | F=1 / M=1（`run` 经父取工厂） | 编排工厂 | `newWikiBatchContext` 等批次工厂 | 外提会把工厂塞进依赖容器，形成换名 god class | 批次工厂独立成真实领域组件后 |
| `WikiIngestFinalizePhase` | 经父对象编排 | 编排工厂 / 锁 | finalize 编排与共享锁（沿既有关系） | 保持既有 finalize 编排与共享锁（§B4 明确保留，本批不改名不强拆） | 有独立 finalize 上下文且不成环后 |
| `WikiPageRevisionService` | F=1 / M=1 | 父类真实业务 | `updatePage` 真实业务链 | 外搬会破坏既有业务链与接口归属 | 页面写服务完成正向拆分后 |
| `WikiPageViewService` | F=1 / M=3 | 父类真实业务 | `getIndex` / `ingest` / `listIssues` | 强拆会形成循环或重复业务 | 页面读模型独立后 |
| `FaqImportBatchService` | F≈9 / M=2 | 父类真实业务链 | `faqChunkCodec` / `faqGuard` / `faqIndexWriter` / `faqChunkRepository` / `taskStore` / `storage` / `fileStorage` / `markImportFailed` / `finalizeImport` | finalize / markFailed 与父服务是真实导入生命周期链 | 导入 finalize 生命周期独立成服务后 |
| `SessionQaResolution` | F=1 / M=3 | 编排 | 经 service 构造 `QaModelSelection` / `QaKbScope` / `QaMentionTagScope` / `QaSearchTargets` | 子协作者均持 service 回引，提取工厂会产生装配回环 | 子协作者窄依赖化完成后 |
| `DataSourceSyncExecutor` | F=10 / M=3（经父） | 运行态编排 | `getDataSource` / `resolveAutoTagIds` / `auditWriter` / `itemOps` / `resultOps` / `dsRepo` / `syncLogRepo` / `connectorRegistry` / `knowledge` / `tenantService` | 直注远超 7 参棘轮；父对象即同步编排上下文 | 同步编排上下文对象（真实内聚）成立后 |
| `ElasticsearchV7/V8SearchClient` + `IndexWriter`（4 类） | F=1 / M=1 | 运行态状态 | `idField`（读 volatile `useKeywordSuffix`）+ request/index 共享 | 直注会快照过期的 keyword-suffix 状态；函数式传递被 §3.1 禁止 | keyword suffix 改为构造期不可变配置后 |
| `ImStreamPipeline` / `ImQaRunner` | F=5 / F=2 | 运行态状态 | `inflight`（共享并发状态）、`qaRequests`、`runFallbackNonStream`、`sessionQaPort`、`checkAndClearStopMarker`、`bindInflight`、`cleanIMContent` | 共享 inflight 运行态与事件总线，强拆需复制状态 | inflight 状态对象独立后 |
| `AgentSuggestedQuestions` | F=1 / M=1 | 父类真实业务 | `agents.getAgentById(agentId, locale)`（含 locale 回落） | 迁走会复制父类业务链；其余依赖已窄注入 | agent 查询能力成独立服务后 |

已消除（对照）：Memory 三协作者（`MemoryUsageWriter` 外提 + promoteInterest 迁入 Catalog）、Auth `UserSessionOps`、Embed 三面、Milvus 两类（`MilvusCollections` 提取）、Hybrid Result/Fusion（`HybridStoreGroupRouter` 保留 params 构造链回引）、RemoteApi 四类（`RemoteApiClientContext`）、OAuth（`OAuthProtocolState` 共享协议态）。
