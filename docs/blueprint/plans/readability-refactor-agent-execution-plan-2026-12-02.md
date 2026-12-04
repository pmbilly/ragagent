# RagAgent 可读性与目录结构改造：Agent 执行方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 本文件是执行交接文档，不是实施结果。
>
> 目标：让普通 Java 工程师能从目录和主类快速找到用例入口、执行流程、数据访问、异步任务、外部适配及生命周期属主。
>
> 路线：现有系统内渐进替换，保留当前行为、测试、契约和守卫；每小步可独立验证、独立回退。

## 1. 执行 Agent 必读

### 1.1 默认执行方式

- 按本文 WP00 → WP19 顺序执行；一个 WP 通过验证后再进入下一个。
- 每个 WP 都是独立改动单元。目录纯移动与代码职责调整不得混在同一 WP。
- 开始前先读当前源码。若某项已经完成，核对引用与测试后记录“已存在”，不得重复重构。
- 失败时停止当前 WP，恢复到该 WP 之前的状态；不得通过放宽测试、增加基线或刷新契约继续前进。
- 不执行 `git commit`、`git push`、`git reset --hard`，不清理或覆盖他人未提交修改。
- 不启动子 Agent，不并行改多个高风险流程。

### 1.2 当前构建事实

根 `pom.xml` 当前聚合 5 个 Maven 模块：

```text
framework
model-runtime
retrieval-engine
agent-engine
app
```

保持现有模块及依赖方向，不新增独立 `contract` 模块，不恢复旧资料中的 `domains/platform/boot` 结构。

app 中现有 17 个业务域，另有 `config` 组合根包。跨域公开面走各域 `api / dto`，不得直连其他域的实现、Repository、Mapper、Domain、Controller 或 Adapter。

### 1.3 行为不变量

本专项不得改变：

- REST 路径、HTTP 方法、状态码、请求/响应字段、错误码与错误文案；
- SSE 事件名、顺序、载荷、成功/异常/取消终态；
- DB Schema、DDL、RLS、Redis Key、已有数据解释；
- 检索条件、排序、召回结果、提示词、模型参数；
- 事务边界、异步执行方式、取消检查点、超时和重试语义；
- 租户上下文传播、批量查询规模、外部调用次数；
- 前端调用方式与现有契约夹具。

禁止运行 `-Dcontract.refresh`，禁止修改前端适配后端变化。

### 1.4 明确排除

- 不再拆分 `IngestSpanRecorder`：当前已拆为 attempt、stage、sub-span、terminal、heartbeat 协作者。
- 不机械清理 `Map<String, Object>`：只处理本文点名的内部业务元组，动态 JSON/SSE/引擎数据不动。
- 不给所有域增加 `impl / application / manager / helper` 等层次。
- 不引入 Spring Modulith、JobRunr、Sa-Token、CQRS/Event Sourcing，不替换 Agent 引擎。
- 不使用 `@Lazy`、字段注入、`ApplicationContext.getBean` 或 Service Locator 解环。
- 不把 `@EventListener/@PostConstruct/@PreDestroy` 搬到普通 `new` 对象。
- 不为了跨包移动批量把包级私有类/方法提升为 `public`。若大量出现，说明包边界不合理，应停止并重评。

### 1.5 在途工作保护

执行前运行：

```bash
git status --short
```

- 保留全部已有修改。
- FAQ 相关文件若仍有未提交修改，WP11 中 `FaqImportTaskStore` 及其 FAQ 关联移动全部跳过，单独记录，不覆盖、不混入本批。
- 不使用整目录覆盖、硬重置或批量格式化来制造“干净 diff”。

## 2. 工作包总览与追溯

### 2.1 五批目录改造

| 编号 | 目录批次 | 对应工作包 |
|---|---|---|
| D1 | session：QA 归类、根包散类、assembly/assembler 歧义 | WP01 |
| D2 | datasource：service/sync、domain/sync、任务与配置归位 | WP06 |
| D3 | knowledge：support 按属主归位、task 分组、api 根包分组 | WP11 |
| D4 | channel：Embed/IM 分组、connector 改名、根包归位 | WP15 |
| D5 | auth、memory：账户/租户及 extraction/recall/write 分组 | WP19 |

### 2.2 十项代码优化

| 编号 | 优化项 | 对应工作包 |
|---|---|---|
| C1 | `QaTurnExecutor` 分离消息写入与异步执行 | WP03、WP05 |
| C2 | steer follow-up 独立执行与恢复 | WP04 |
| C3 | `SessionKnowledgeQaService` 删除兼容转发 | WP02 |
| C4 | `AgentSuggestedQuestions` 内部数据 record 化 | WP08 |
| C5 | 推荐问题范围解析与 Agent 读取回引治理 | WP09 |
| C6 | DataSource 同步任务入口与显式依赖 | WP07 |
| C7 | 一次性同步与流式同步分路径 | WP10 |
| C8 | Wiki revision/view/stats 依赖与职责归位 | WP12、WP13 |
| C9 | Wiki ingest Runner/Finalize 回引治理 | WP14 |
| C10 | IM Channel 生命周期、装配及 QA 回引治理 | WP16～WP18 |

### 2.3 执行顺序

```text
WP00 预检
WP01～WP05  session 目录 + C3/C1/C2
WP06～WP07  datasource 目录 + C6
WP08～WP09  agentmanagement C4/C5
WP10        datasource C7
WP11～WP14  knowledge 目录 + C8/C9
WP15～WP18  channel 目录 + C10
WP19        auth/memory 目录 + 最终门禁
```

WP08～WP09 放在 DataSource 两条路径拆分之前，是为了让高风险的 DataSource 改造中间插入一个独立、可回退的稳定交付点，不代表可以并行改代码。

## 3. 每个 WP 的统一执行流程

1. **预读**：读目标类、全部仓内调用方、现有测试和 `package-info`。
2. **确认现状**：若目标类/路径已变化，按当前代码调整精确文件清单，不改变 WP 目标。
3. **行为保护**：代码职责调整前，新增 characterization test 必须先在旧实现上通过。
4. **小步修改**：一个 WP 内按方法或文件逐批迁移，每步保持可编译。
5. **旧引用清零**：搜索旧包名、旧构造调用、旧转发，目标范围内必须为 0。
6. **测试镜像**：目录移动后同步移动测试包，确认 Surefire 实际发现测试。
7. **定向验证**：运行本 WP 指定测试和架构测试。
8. **批次门禁**：每个目录批次结束运行全量守卫；最终运行全量 Maven verify。
9. **记录结果**：列出修改文件、测试实际数量、跳过项、基线变化和未执行环境测试。

通用架构测试：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='ArchitectureRulesTest,ContractBoundaryRulesTest,EngineAssemblyBoundaryTest,EnginePackageLayoutTest,PackageRestructureBoundaryTest'
```

通用卫生检查：

```bash
git diff --check
bash scripts/run-guards.sh
```

最终全量门禁：

```bash
mvn -B clean verify
python3 scripts/dev/test-summary.py
git diff --check
bash scripts/run-guards.sh
```

`test-summary.py` 只读取已有 Surefire XML，不是测试执行命令。任何通配符测试命令都必须检查报告中的实际发现数量，不能把 0 测试当作通过。

---

# 批次一：session 目录与 QA 主链

## WP00：全任务预检与基线记录

- [ ] 记录 `git status --short`，确认 FAQ 等在途文件。
- [ ] 运行通用架构测试和 `bash scripts/run-guards.sh`，记录已有失败；不得把既有失败写成本批引入。
- [ ] 建立目标类调用清单：
  - `QaTurnExecutor`
  - `SessionKnowledgeQaService`
  - `AgentSuggestedQuestions`
  - `DataSourceService` / `DataSourceSyncExecutor`
  - `DefaultWikiPageService` 及 revision/view
  - `WikiIngestBatchHandler` / `WikiIngestRunner` / `WikiIngestFinalizePhase`
  - `ImTurnOrchestrator` / `ImStreamPipeline` / `ImQaRunner`
- [ ] 记录目标文件的大文件、长方法、参数数量和包规模基线条目。

**完成条件**：基线和在途文件明确；没有生产代码修改。

## WP01：D1，session 纯目录移动

**只做包移动、import、测试镜像和包文档，不做职责调整。**

### 目标结构

```text
session/
├── attachment/
├── qa/
│   ├── knowledge/
│   ├── agent/
│   ├── sse/
│   ├── suggestion/
│   ├── tool/
│   └── config/QaWiring.java
├── rag/
├── assembler/SessionAssembler.java
└── service/                  // 只留非 QA 会话服务
```

### 移动清单

| 当前位置 | 目标位置 |
|---|---|
| `session/MessageAttachmentsPrompt.java` | `session/attachment/` |
| `session/PipelineMessageAttachmentView.java` | `session/attachment/` |
| `session/service/SessionKnowledgeQaService.java` | `session/qa/knowledge/` |
| `SessionQaResolution`、`QaExecutionPlanAssembler`、`QaPipelineRunner`、`QaKnowledgeSearchExecutor` 及其知识 QA 私有协作者 | `session/qa/knowledge/` |
| `session/service/SessionAgentQaService.java`、`Agent*Assembler`、`AgentResolver` 等 Agent QA 协作者 | `session/qa/agent/` |
| `session/service/sse/` | `session/qa/sse/` |
| `session/service/suggestion/` | `session/qa/suggestion/` |
| `session/service/tool/` | `session/qa/tool/` |
| `session/assembly/QaWiring.java` | `session/qa/config/` |
| `TurnLifecycle`、`TurnMessageGate`、`SteerRunCoordinator` 等 Turn 协作类型 | `session/qa/`，若跨 knowledge/agent 子包会导致可见性扩散，则暂留原包并记录 |

### 可见性纪律

- 这是平移，不是把所有 QA 类公开化。
- 若 knowledge/agent 子包划分导致大量包级私有成员需要公开，保留它们在同一个 `qa/knowledge` 或 `qa/agent` 包；必要时暂缓该子包移动。
- `session/rag` 不动，管线与 QA 编排继续分离。
- `session/assembler` 保留，删除空 `assembly` 包。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='SessionKnowledgeQa*Test,SessionQa*Test,Qa*Test,KnowledgeQa*Test'
```

随后运行通用架构测试、守卫和 `git diff --check`。

**完成条件**：旧包 import 为 0；测试实际执行；无可见性大范围扩散；无行为修改。

**回退**：仅还原本 WP 的包移动与 import。

## WP02：C3，删除 SessionKnowledgeQaService 兼容转发

### 保留职责

```text
knowledgeQA()
knowledgeQAByEvent()
searchKnowledge()
SessionLookupScope 的设置/清理
取消探针 ThreadLocal 的设置/清理
```

### 迁移对象

逐个处理：

- `isAgentMode`
- `resolveRetrievalTenantId`
- `resolveChatModelId`
- `restrictMentionsToAgentScope`
- `resolveKnowledgeBases`
- `buildSearchTargets`
- `findKnowledgeBase`
- `mergeTagScopesByKb`
- `uniqueNonEmptyStrings`
- `intersectStrings`
- `hasKnowledgeRetrievalScope`
- 其他确认仅为静态/实例转发的方法

### 步骤

1. 对每个方法全仓搜索调用方。
2. 调用方改为依赖真实属主，例如 `SessionQaResolution`、`QaScopeSupport` 或实际工具类。
3. 每次只迁移一个方法，确认旧引用为 0 后删除旧方法。
4. 不移动 `CANCEL_PROBE`，不抽新的请求 Scope 类，不改变清理时机。
5. 若某方法是真实跨域公开契约，不得直接删除；先记录消费者并保留，单独说明。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='SessionKnowledgeQa*Test,SessionQa*Test,Qa*Test,KnowledgeQa*Test'
```

**完成条件**：目标纯转发删除；仓内旧调用为 0；当前 4 协作者结构不变；ThreadLocal 和请求作用域语义不变。

## WP03：C1a，抽取 QaTurnMessageWriter

### 目标

新增包级内聚协作者 `QaTurnMessageWriter`，只负责：

- `persistTurnOrFail`
- `persistTurnMessages`
- `applyAgentConfigSnapshot`
- `buildUserMessage`
- `rollbackTurnMessages`

`QaTurnExecutor` 保留 createdUser/createdAssistant 判定、SSE 建立失败后的回滚调用及原异常语义。

### 步骤

1. 先用现有 `QaTurnExecutorNormalFailureTest`、消息/契约测试固定行为；缺失时补以下 characterization tests：
   - user/assistant 同时创建；
   - 只创建 user 或 assistant；
   - assistant executionContext 已存在/不存在；
   - 建流失败删除已创建消息；
   - 删除失败仍按原逻辑尽力而为；
   - 消息落库异常仍映射原 `SessionCode.TURN_PERSIST_FAILED` 和 HTTP 500。
2. `QaTurnMessageWriter` 显式依赖 `MessageService`，不得依赖 `QaTurnExecutor`。
3. 保持 `OffsetDateTime.now()`、附件合并顺序、AgentConfigSnapshot 写入和 ID 回填原逻辑。
4. 不在本 WP 动虚拟线程、follow-up、NORMAL/AGENT 终态。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='QaTurn*Test,QaSseOrchestratorTest,KnowledgeQa*Test'
```

**完成条件**：`QaTurnExecutor` 不再包含消息构造/落库私有实现；消息行为测试全通过；无新增大于 7 参构造器。

## WP04：C2，抽取 SteerFollowUpRunner

### 目标

从 `QaTurnExecutor` 移出：

- follow-up 虚拟线程启动；
- skip-SSE 完成等待的编排中可独立部分；
- `recoverFailedFollowUp`；
- follow-up 启动失败后的 assistant 收尾与 live-run 清理。

### 依赖方向要求

禁止形成：

```text
QaTurnExecutor → SteerFollowUpRunner → QaTurnExecutor
```

优先采用单向回调：

```text
QaTurnExecutor → SteerFollowUpRunner
```

执行时由 `QaTurnExecutor` 传入窄的执行回调，例如：

```java
steerFollowUpRunner.run(followUp,
        next -> executeQaInternal(next, QaMode.AGENT, false, null));
```

`SteerFollowUpRunner` 只定义包内所需回调，不运行时查 Bean，不使用 `@Lazy`。

### 必补行为保护

- follow-up 正常完成；
- runner 未启动即异常，`asyncDone` 不永久等待；
- 执行中异常仍完成半成品 assistant；
- live-run 清理失败仍是尽力而为；
- 清理后不会遗留持续 409；
- 重复 follow-up 不改变现有调度顺序。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='QaTurn*Test,*Steer*Test,KnowledgeQa*Test'
```

**停止条件**：无法在不形成构造器环、不改变异步完成信号的情况下抽取，则恢复 WP04，保留 WP03 成果并报告，不得强行加 `@Lazy`。

## WP05：C1b，抽取 QaAsyncTurnRunner

### 目标结构

```text
QaTurnExecutor                 // 同步入口、消息写入调用、SSE 建立、启动/等待
QaTurnMessageWriter            // WP03
SteerFollowUpRunner            // WP04
QaAsyncTurnRunner              // 本 WP：虚拟线程、租户、引擎执行、异常与异步收尾
QaTurnFinalizer                // 已存在，继续统一终态写库
QaSseOrchestrator              // 已存在，继续负责 SSE
```

### 移动范围

- `persistLastRequestStateAsync`
- `startAsyncRunner`
- NORMAL 早段失败/取消的异步兜底，可优先归入现有 `QaTurnFinalizer`
- AGENT 终态、steer backlog、live-run 清理的异步编排

可先抽一个真实的 `QaEngineDispatcher` 负责 NORMAL/AGENT 二选一，避免把两个 QA Service 连同所有协作者塞进一个超过 7 参的构造器。

### 不得改变

- `TenantContextSnapshot.capture()` 和 effectiveTenantId 处理；
- `TenantScope.run` 范围；
- `SessionLookupScope.mark/clear` 时机；
- `Thread.interrupted()` 清中断位；
- 错误事件的 `wireText`、stage、sessionId 和原错误前缀；
- `asyncDone.complete` 时机；
- NORMAL/AGENT 非对称终态的现有兜底语义。

### 验证与停止条件

运行 WP03/WP04 全部测试以及：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='QaTurn*Test,QaSseOrchestratorTest,SessionKnowledgeQa*Test,KnowledgeQa*Test'
```

必须覆盖成功、失败、取消、SSE 唯一终态、消息完成、租户传播和 follow-up。若这些行为无法由测试证明，停止在 WP04，不执行 WP05。

---

# 批次二：datasource 目录与同步用例

## WP06：D2，datasource 纯目录移动

### 目标结构

```text
datasource/
├── connector/                  // 不动厂商内部结构
├── service/
│   └── sync/
├── domain/
│   └── sync/
├── task/
├── config/
└── controller/
```

### 移动清单

| 类型 | 文件 |
|---|---|
| `service/sync` | `DataSourceSyncExecutor`、`DataSourceSyncResultService`、`DataSourceSyncAuditWriter`、`DataSourceSyncInitiatorResolver`、`DataSourceItemWriter` |
| `domain/sync` | `DataSourceSyncPayload`、`SyncCursor`、`SyncResult`、`SyncLog`、`SyncItemError`；其他 Sync 专属类型按消费者一并迁移 |
| `task` | 队列、Scheduler、Redis/InProcess 实现；`DataSourceSyncEnqueueException` 从域根移入 |
| `config` | `DataSourceTaskQueueWiring` 等纯配置类 |
| 保留 `service` 根 | `DataSourceService`、`DataSourceReadService`、`DataSourceConfigCodec` 及非 Sync 协作者 |
| 保留 `domain` 根 | `DataSource`、`DataSourceConfig`、`Resource` 等非 Sync 类型 |

只做移动，不修改任务入口和构造器。同步移动测试并更新包文档。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='*DataSource*Test'
```

随后运行通用架构测试与守卫。

## WP07：C6，DataSource 同步任务入口与显式依赖

### WP07a：任务入口

1. 新增 `datasource/task/DataSourceSyncTaskHandler`。
2. 将 `DataSourceService.handle(DataSourceSyncPayload)` 及队列消费入口迁到该类。
3. `DataSourceService` 保留 CRUD、凭据、连接校验、manualSync、pause/resume。
4. 更新所有队列/wiring 调用方，旧 `DataSourceService.handle` 引用为 0 后删除。

本小步可暂时保留 Executor 回引，下一步立即处理，不在此处制造额外异步语义。

### WP07b：先缩小 StreamSyncHandler

`StreamSyncHandler` 不再持有 `DataSourceService`，只显式接收：

- `DataSourceItemWriter`
- DataSourceRepository
- SyncLogRepository
- 当前 `DataSource / SyncLog / SyncResult / tagIds`

保持 `emit` 的中断检查、单条失败语义和 `checkpoint` 的尽力而为更新。

### WP07c：显式化 Executor 依赖

逐步替换 `service.xxx`：

- `DataSourceSyncResultService`
- `DataSourceItemWriter`
- `DataSourceSyncAuditWriter`
- DataSource/SyncLog Repository
- TenantConfigLookup
- KnowledgeBase 查询端口
- ConnectorRegistry
- AutoTagProvider

优先复用现有协作者；不得新建装满依赖的 `DataSourceSyncContext` 参数袋。若构造器将超过 7 参，先完成 WP10 的真实路径拆分，再完成最终依赖收敛；不得新增参数基线。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='DataSourceServiceTest,*DataSourceSync*Test,*DataSourceTaskQueueTest,DataSourceHttpContractTest'
```

**完成条件**：任务入口不再属于 CRUD Service；StreamSyncHandler 无 Service 回引；所有新增构造器符合现有参数门禁。

## WP08：C4，AgentSuggestedQuestions 内部数据 record 化

这是独立工作包，不修改 agentmanagement 目录结构。

### 改法

- 用 `SuggestedQuestion(question, source, knowledgeBaseId)` 替代 `Object[]{question, source, knowledgeBaseId}`。
- 用明确的 `QuestionCandidateRow(metadata, knowledgeId, knowledgeBaseId)` 替代 `AgentQuestionRepository` 两条推荐查询返回的 Map 行。
- 类型可作为内聚类中的嵌套 record，避免为小类型制造无意义文件；Repository 返回类型必须对其调用方可见。
- metadata 仍是原 JSON 字符串，解析位置、trim、去重、roundRobin 和截断不变。

### 不做

- 不改 REST JSON。
- 不改数据库 jsonb。
- 不改 `AgentSuggestionPort` 的 String 返回契约。
- 不处理其他动态 Map。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='AgentSuggestedQuestionsTest,*AgentSuggestion*Test'
```

**完成条件**：目标 `Object[]` 和两条查询行 Map 清零；推荐问题输出及顺序不变。

## WP09：C5，推荐问题范围解析与 Agent 回引治理

### 目标

```text
AgentSuggestedQuestions           // 推荐问题编排、候选混合
SuggestionScopeResolver           // tag/KB/租户范围解析
AgentQuestionRepository
KnowledgeBaseCatalogPort
Agent 配置读取能力                 // 单向依赖，不回引 CustomAgentService
```

### 步骤

1. 为 `AgentSuggestedQuestions` 的范围解析补 characterization tests：all/none/default、tag 合并、跨租户分组、空范围、quick-answer 能力过滤。
2. 抽 `SuggestionScopeResolver`，只迁范围解析，不同时拆 metadata/roundRobin。
3. 解决 `agents.getAgentById(agentId, locale)`：
   - 优先评估现有 `AgentLookup` 是否能无行为差提供相同 `CustomAgentResult`；
   - 若不能，将现有读取实现抽为真正独立的 `AgentReadService`，由 `CustomAgentService` 和 `AgentSuggestedQuestions` 共同依赖；
   - 不得创建 `CustomAgentService → AgentSuggestedQuestions → CustomAgentService` 环。
4. `CustomAgentService.tenantId()` 改为现有租户读取面的显式调用，不改变租户推导。
5. `AgentSuggestedQuestions` 通过构造器获得协作者，删除 `new AgentSuggestedQuestions(this, ...)`。

**注意**：现有 `agentmanagement.api.AgentSuggestionPort` 是对外“生成建议问题”端口，不能拿它充当内部 Agent 配置读取端口。

### 验证与停止条件

运行 WP08 测试及 Agent HTTP/Service 相关测试。若 Agent 配置读取无法在不复制逻辑、不形成依赖环的情况下抽离，保留 WP08，停止 WP09 并报告，禁止用 `@Lazy` 解环。

## WP10：C7，一次性同步与流式同步分路径

### 目标

```text
DataSourceSyncExecutor            // 加载任务上下文、选择路径
BatchDataSourceSyncRunner         // fetchAll/fetchIncremental
StreamingDataSourceSyncRunner     // fetchStream/emit/checkpoint
DataSourceSyncResultService       // 共享结果落库，不复制
```

必要时抽真实的任务上下文 Loader，但禁止只换名的依赖大袋。

### 必补行为保护

- full 第一次 attempt=0 清 cursor；其他情况按原逻辑续跑；
- `PartialFetch` 的结果与 warning；
- `RssFetchState` 的 items/cursor/error 组合；
- 全部条目失败；
- 流式 emit 中断；
- checkpoint cursor、计数和 SyncLog 更新；
- 数据源/KB/日志不存在时的取消或正常返回；
- paused 状态及所有原错误文案。

### 完成条件

- 两条路径可独立阅读；
- `DataSourceSyncExecutor` 与 StreamSyncHandler 不再通过 `DataSourceService` 取依赖；
- `new DataSourceSyncExecutor(this)` 为 0；
- 构造器参数、事务、重试、cursor 和错误语义全部通过现有门禁。

运行 WP07 全部测试、通用架构测试和全量守卫。

---

# 批次三：knowledge 目录、Wiki page 与 ingest

## WP11：D3，knowledge 纯目录移动

### 11A：support 按属主归位

| 当前类型 | 目标 |
|---|---|
| `ChunkNotFoundException`、`ChunkRevisionConflictException`、`ChunkRowViews` | `service/chunk` 或对应 Chunk domain 包 |
| `KnowledgeBaseConfigCodec`、`KnowledgeBaseConfigMaps`、`KnowledgeBaseRowViews` | `service/base` |
| `QuestionBatchPlanner`、`QuestionGenerationPolicy` | `service/enrichment` |
| `KnowledgeTaskProgressStore`、`KnowledgeTaskRunner`、`KnowledgeTaskIdCodec`、`SubtaskDrain` | `task` 或本 WP 新建的任务子包 |
| `FfmpegMedia`、`MediaFileTypes`、`MediaPipelineDeps` 等媒体处理支持 | `task/ingest` |
| `support/access` | 现有 `service/access` |
| `FaqImportTaskStore` | 目标为 `service/faq`，但 FAQ 有在途修改时跳过 |

剩余类逐个按真实消费者归位；不得把 support 整体改名成另一个杂物包。

### 11B：task 分组

```text
knowledge/task/
├── ingest/       // Pipeline、Worker、Executor、StateMachine、Stage、Writer、文本/媒体处理
├── queue/        // Queue、Redis/InProcess、进度与任务 Store
└── span/         // 不动
```

`KnowledgeProcessWiring`、`KnowledgeRedisWiring` 等配置归 `knowledge/config`。

### 11C：api 根包分组

按真实消费者形成：

```text
api/text/       // CodePoints、Tokens
api/parser/     // ParserEngineRules、DocReaderParsePort
api/prompt/     // ExtractPrompts、PromptInstructions
api/image/      // ImageInfoMatchUtil 等
```

已有 `api/kb / chunk / catalog` 等保持。若某工具只有 knowledge 域内消费者，收回对应内部包，不保留在公开 `api`。

### 约束

- `knowledge/wiki` 不在本 WP 大拆。
- `wiki/service/ingest` 的包级私有协作者不得为目录美观批量公开。
- 纯目录移动，不同时执行 C8/C9。

### 验证

运行受影响的 Knowledge/Chunk/FAQ/Wiki 测试、通用架构测试与全量守卫；检查包规模基线，只减不增。

## WP12：C8a，Wiki revision/view 去除 DefaultWikiPageService 整体回引

### Revision

`WikiPageRevisionService` 显式获得：

- `WikiPageRepository`
- 只包含 `updatePage` 能力的窄回调/端口

纯函数 `revisionFromPage`、`copyPage` 不需要为去静态调用创建 Service。

### View

`WikiPageViewService` 显式获得：

- `WikiPageRepository`
- index page 查询的窄能力
- revision/issue 查询能力
- `ObjectProvider<WikiPendingOpsCounter>`、`ObjectProvider<WikiActiveFlag>`，保持可选语义

这些类当前是普通 `new` 协作者，可用窄构造参数或方法引用完成单向装配，不必为了“Spring 化”制造构造器环。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='WikiPageServiceTest,WikiPageRevisionServiceTest,WikiPageRepositoryTest'
```

**完成条件**：`new WikiPageRevisionService(this)`、`new WikiPageViewService(this)` 为 0；回滚仍以普通编辑执行；异常包装和可选 Provider 语义不变。

## WP13：C8b，Wiki stats 独立

1. 新增 `WikiPageStatsReader`。
2. 从 `WikiPageViewService.getStats` 迁出：
   - countByType/countOrphans；
   - totalLinks；
   - recentPages；
   - pendingTasks/active；
   - pendingIssues。
3. View 保留列表和索引视图。
4. 保持 best-effort 默认值、recent 排序、分页参数和返回字段不变。

运行 WP12 测试，并补 stats 的 pending/active 查询失败、空结果、recent 和 pendingIssues 测试。

## WP14：C9，Wiki ingest Runner/Finalize 回引治理

### 当前目标调用

```text
WikiIngestBatchHandler → new WikiIngestRunner(this)
WikiIngestRunner       → new WikiIngestFinalizePhase(this)
```

### 步骤

1. 先列出 Runner/Finalize 对 handler/runner 的全部字段与方法访问。
2. 复用 `WikiIngestBatchHandlerTest`、`WikiIngestRetryTest`、`WikiIngestServiceTest` 固定 Lite/Standard、认领、释放、重试和 finalize 行为。
3. Runner 显式获得 ingestService、modelResolver、kbLookup、spans 等实际依赖。
4. Map/Reduce 已使用 `WikiIngestStageContext`，保持其“跨阶段共享依赖”定位；不得把 Handler 全部字段塞进去。
5. FinalizePhase 获得真实 finalize 依赖或窄回调，不持有整个 Runner。
6. `WikiIngestBatchHandler` 最终只保留任务入口、Stats 与阶段编排。
7. 只有完成依赖治理后，才评估 ingest 是否还需按 map/reduce/finalize 拆包；本 WP默认不再拆包。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='*WikiIngest*Test,*WikiPage*Test'
```

**完成条件**：两个目标 `new X(this)` 为 0；Lite/Standard 锁、claim 释放、requeue、finalize 顺序和观测行为不变。

---

# 批次四：channel 目录与 IM 生命周期

## WP15：D4，channel 纯目录移动

### 目标结构

```text
channel/
├── service/
│   ├── embed/
│   └── im/
├── connector/                  // 原 channel/channel
├── config/
├── support/
├── runtime/                    // 本 WP 可暂留
└── api/
```

### 移动清单

- `EmbedChannelService`、`EmbedSecretCodec`、`EmbedSsoSecretService` → `service/embed`
- 所有 `Im*` Service 协作者 → `service/im`
- `channel/channel/<vendor>` → `channel/connector/<vendor>`，厂商内部不动
- `EmbedWiring` → `channel/config`
- `PlainTextErrorReportValve` → `channel/support`；若其实际是配置 Bean，则放 `channel/config`
- `QaAttach/QaTask/QaOutcome/InflightEntry` 等内部执行类型在本 WP 不动，WP18 处理

不得把 IM 内部 record 放入跨域 `api`。同步移动测试、更新包文档和 wiring 注册。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='*Im*Test,*Embed*Test,QaQueueTest'
```

随后运行通用架构测试和全量守卫。

## WP16：C10a，拆出 ImChannelLifecycleService

### 迁移范围

从 `ImTurnOrchestrator` 迁出：

- `registerAdapterFactory`
- `adapterFor`
- `onChannelChanged`
- `startChannelsOnReady`
- `stop`
- `deleteChannelsByAgent`

`ImTurnOrchestrator` 保留 `handleMessage` 和一轮 IM QA 编排。

### 步骤

1. 先补 Adapter 注册、启动、变更、停止和删除 characterization tests。
2. 将生命周期方法及其实际依赖迁到 `ImChannelLifecycleService`。
3. 逐调用方迁移，旧 Orchestrator 生命周期入口引用为 0 后删除。
4. `@EventListener`、启动回调和销毁回调必须仍在 Spring Bean 上。
5. 不在本 WP 改 `ImStreamPipeline/ImQaRunner` 回引。

**停止条件**：生命周期回调或 Adapter 状态无法保持唯一属主，则恢复本 WP，不用双入口兼容。

## WP17：C10b，收拢 IM 手工装配

1. 将 `ImTurnOrchestrator` 构造器中的手工对象图迁到 `channel/config` 的明确装配点。
2. 候选包括 `ImStreamPipeline`、`ImQaRunner`、`ImSessionResolver`、`ImQaRequests`、`ImAttachmentPreparer`、`ImTurnStopService`、`ImInboundGuard`、`ImKnowledgeBridge`、`ImChannelRuntime`。
3. 每类只能有一个 Bean/实例属主，不得组件扫描与 `@Bean` 双装配。
4. 新增配置类按现有 wiring-point 规则登记。
5. `streamManagerRef` 等现有可后期设置的可变引用必须保留原有时机，不得提前解析 Optional Bean。

运行 WP15/WP16 测试及启动装配测试；若暂时无法安全迁移某个普通对象，保留手工构造并记录，不一次性强行迁移全部。

## WP18：C10c，ImStreamPipeline/ImQaRunner 窄依赖与内部 record 归位

### 步骤

1. 列出两个协作者对 `ImTurnOrchestrator` 的全部访问。
2. 分别定义 stream 与 QA 所需的最小能力，不共用一个巨大的 `ImTurnPort`。
3. 用显式构造参数、值对象或窄回调替换整体 `this`。
4. `QaAttach/QaTask/QaOutcome/InflightEntry` 移为 `service/im` 包内执行模型；只有真实跨域消费者才能进 `api`。
5. 不复制 `channelStates`、inflight、QaQueue 等共享状态，状态属主唯一。

### 必补验证

- IncomingMessage 正常处理；
- QA 成功/异常；
- STOP 与 interrupt；
- SSE/stream 唯一终态；
- Adapter 回调；
- inflight 清理；
- 共享 Channel 状态不丢失。

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='*Im*Test,*QaQueueTest,*Embed*Test'
```

**完成条件**：`new ImStreamPipeline(this, ...)` 和 `new ImQaRunner(this, ...)` 为 0；无新增 `@Lazy`、Service Locator 或共享状态副本。若测试不足以证明 SSE/取消安全，停止并保留 WP16/WP17 中已验证的独立成果。

---

# 批次五：auth、memory 目录与总验收

## WP19：D5，auth/memory 纯目录移动与最终门禁

### 19A：auth

优先做低可见性风险分组：

```text
auth/controller/account/
auth/controller/tenant/
auth/service/account/
auth/service/tenant/
auth/dto/account/
auth/dto/tenant/
```

- Auth/Oidc/Session/注册登录归 account。
- TenantMember/Invitation/Catalog/KV 等归 tenant。
- `PromptTemplateCatalog` 从域根移到 `service` 或明确的提示词目录包。
- `LegacyStorageMigrationRunner` 移到 `auth/task` 或现有启动任务包。
- `auth/apikey`、`auth/system` 保持纵向结构，不重排。

若某次移动需要显著提升可见性，缩小本步范围，不做全域一次性迁移。

测试：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='Auth*Test,*Tenant*Test'
```

### 19B：memory

```text
memory/service/extraction/
memory/service/recall/
memory/service/write/
memory/domain/extraction/
```

- ExtractionService/Llm/ModelResolver/TranscriptReader → extraction。
- RecallService/RecallSelector/TopicResolver/SearchResult → recall。
- WritePipeline/WriteGate/UsageWriter/Scope 相关 → write。
- `MemoryExtract*`、`MemoryExtraction*` domain 类型 → `domain/extraction`。
- `MemoryContext` 当前只被 `MemoryScopeGate` 使用，移到 `service` 或 `service/write`，不留域根。
- `MemoryService`、Catalog、Insight 可留 `service` 根。

测试：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='Memory*Test'
```

### 19C：文档与生成物

- 更新本专项触及包的 `package-info.java`，描述当前真实路径和依赖。
- 清除注释中的旧 `contract/platform/domains/boot` 路径表述。
- 使用现有生成脚本的 `--check` 验证文档，不手改生成物伪造一致。
- 若生成器本身仍输出旧模块图，单独修正生成器数据源；不得同时改业务行为。
- 基线只因真实改善下调，不新增豁免。

### 19D：最终门禁

按顺序执行：

```bash
git diff --check
bash scripts/run-guards.sh
mvn -B clean verify
python3 scripts/dev/test-summary.py
```

保留 CI 的 guards、backend、docker、frontend、integration、PG 租户隔离等 job 语义。本地未运行 Testcontainers、真实 PG、Redis 或 provider 测试时，必须明确写“未运行/交由 CI”，不得声称通过。

## 4. 总体验收清单

### 4.1 十项代码优化

- [ ] C1：`QaTurnExecutor` 不再含消息构造私有实现和虚拟线程执行细节。
- [ ] C2：follow-up 线程与失败恢复有独立属主，无构造器环。
- [ ] C3：目标 SessionKnowledgeQaService 纯转发及旧调用为 0。
- [ ] C4：推荐问题目标 Object[]/查询行 Map 为 0，输出不变。
- [ ] C5：SuggestionScopeResolver 归位，`new AgentSuggestedQuestions(this, ...)` 为 0。
- [ ] C6：DataSource 队列任务入口离开 CRUD Service，StreamSyncHandler 无整体 Service 回引。
- [ ] C7：Batch/Streaming 路径独立，`new DataSourceSyncExecutor(this)` 为 0。
- [ ] C8：Wiki revision/view/stats 职责明确，两个 page `new X(this)` 为 0。
- [ ] C9：Wiki ingest 两个目标 `new X(this)` 为 0。
- [ ] C10：IM 生命周期独立，两个目标 IM `new X(this, ...)` 为 0。

### 4.2 五批目录改造

- [ ] D1：session QA、attachment、config 归类，空 assembly 包删除。
- [ ] D2：datasource service/sync、domain/sync、task/config 归类。
- [ ] D3：knowledge support 按属主减少，task/api 分组；FAQ 跳过项有记录。
- [ ] D4：channel Embed/IM/connector/config/support 归类。
- [ ] D5：auth、memory 目标分组完成，无大规模可见性扩散。

### 4.3 行为与工程门禁

- [ ] REST/SSE/DB/Redis/检索/提示词/事务/异步/取消行为不变。
- [ ] 未运行 `contract.refresh`，前端无需修改。
- [ ] 目标旧包名、旧构造、旧转发全仓引用为 0。
- [ ] 包 SCC、跨域直连、wiring 和模块边界不新增违例。
- [ ] 文件、长方法、参数、包规模等基线只减不增。
- [ ] 所有目标测试实际发现并执行，失败为 0，跳过逐项解释。
- [ ] 全量守卫和 Maven verify 通过；未运行环境测试如实记录。
- [ ] 没有覆盖 FAQ 或其他在途修改，没有无关格式化 diff。

## 5. 执行结果汇报格式

每个 WP 完成后，用以下格式向 owner 汇报，再进入下一 WP：

```text
WP 编号与状态：完成 / 阻塞 / 跳过
目标：
实际修改文件：
新增或修改测试：
实际执行测试数 / 失败数 / 跳过数：
架构与守卫结果：
基线变化：
旧引用清零证据：
未运行的环境测试：
回退点：
阻塞或偏差：
```

任一 WP 阻塞时，不得把后续 WP 写成完成，也不得用“整体结构已基本完成”替代未验证项。
