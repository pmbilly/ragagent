# 第二批收尾与 AgentEngine SteerIntake 首切片实施方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 日期：2026-11-29
> 用途：交给执行 Agent 直接实施
> 工作区：`/Users/billy/ragagent`
> 范围：第二批 QA／验收收尾，以及 AgentEngine 状态所有权重构的第一个窄切片

## 1. 任务目标

本批按固定顺序完成两组工作：

1. **第二批收尾**
   - 恢复 QA 阶段耗时统计与进度窗口收尾的旧顺序。
   - 将 `qa.setup` 与 `SessionLookupScope.mark()` 的当前顺序登记为有意偏差，不再反复搬动上下文属主。
   - 补齐 freeze、取消优先级、搜索异常 HTTP 状态和批量零引用的表征缺口。
   - 回写第二批实际实施与验收结果，清理方案文档的行尾空白。
2. **AgentEngine `SteerIntake` 首切片**
   - 先用直接表征测试钉住 steer drain 的失败、重试、顺序和事件契约。
   - 删除 `SteerIntake` 对整个 `AgentEngine` 的回引，只保留事件总线依赖。
   - 每次 drain 显式接收当时的 `SteerSink`，保留 `setSteerSink` 的晚绑定语义。
   - 收紧 A18 棘轮基线，但不动其他 AgentEngine 协作者。

执行顺序固定为：

```text
WP0 基线与工作区保护
→ WP1 第二批收尾
→ WP2 SteerIntake 前置表征
→ WP3 SteerIntake 窄依赖生产改造
→ WP4 A18 基线收紧
→ WP5 总验收
→ WP6 结果回写与交付
```

**WP2 的前置表征未在当前生产实现上通过前，不得开始 WP3。**

## 2. 已验证基线

以下结论已经由审查方实际检查或运行，执行 Agent 以其为起点，不需要在 WP0 重复整套全量验收；WP5 必须重新运行最终验收。

### 2.1 第二批已完成的主体工作

- `SessionKnowledgeQaService` 已由约 680 行降至 227 行，保留兼容门面。
- 四个 QA 协作者的宿主字段、`SessionQaResolution(this)` 和静态宿主回引均已删除。
- 执行计划装配、Pipeline Runner 和无 LLM 知识搜索职责已拆开。
- 根 POM 与 `SourceRoots` 已自动对账，PostgreSQL 报告已有存在、非零执行、零失败和零跳过硬门槛。
- `KnowledgeTagRepository` 已有真实 PostgreSQL 直测。

### 2.2 已有测试证据

- 第二批目标测试：118 条，0 失败、0 错误、0 跳过；其中新 QA 表征 34 条。
- 真实 PostgreSQL：`PostgresTenantIsolationIT` 20 条，`PostgresTenantLineAutoIT` 3 条，共 23 条，全部执行且全绿。
- PostgreSQL 报告脚本独立探针已验证：有效报告退出 0；缺文件、存在 skipped、tests=0、坏 XML 和目录缺失均退出 1。
- `mvn clean verify`：退出码 0、`BUILD SUCCESS`，耗时约 6 分 22 秒。
- app 模块报告为 4487 条；五模块报告合计 5504 条，0 失败、0 错误。
- 全量中的 2 个既有环境性跳过是：
  - `RemoteApiChatTest.liveRemoteApiChat`：缺 API Key。
  - `JiebaTokenizerDiffTest.sdkTokenizeMatchesGo`：缺 `/tmp/tencent/vectordatabase/data/default_stopwords.txt`。
- 旧数字口径不得混用：4449 是第一批 app 模块数，不是五模块合计；第二批 app 增加 38 条，即 34 条 QA 表征、3 条 SourceRoots 和 1 条 A22。
- 当前共有 10 个版本化迁移文件，版本到 V12；V6／V7 不存在。

以上是历史基线，不是本批必须写死的测试总数。本批新增测试后，总数应按实际报告增加。

### 2.3 当前工作区与未验证边界

- 编写本方案时分支为 `v0.11.8`，HEAD 为 `02d5dfa5d`，工作区干净；执行时重新记录，不得据此覆盖执行前出现的新改动。
- 第二批主体改动已在近期提交中，但当前 HEAD 尚无任何已获取远端分支包含记录，不能宣称 CI 已通过。
- 真实模型和真实检索引擎 E2E 未运行；Recording／Mockito 测试不能替代这类运行时验收。
- 8083 开发服务加载的是旧产物：审查时进程启动于 15:50:18，新构建产物时间为 16:15:54。本批不自行重启。
- Flyway 在 PostgreSQL 17.9 上仍提示正式支持到 PostgreSQL 16；本批不升级依赖，也不把该警告伪造成新失败。

## 3. 执行契约

- 在当前 HEAD 和工作区之上增量修改。禁止 `git reset`、`git rebase`、`git clean`、强制 checkout、全仓格式化和删除既有测试。
- 不自行 commit／push。若执行前已有未提交改动，先识别归属并保护；无法安全区分时暂停并回报。
- 不处理 `ThinkPhase`、`ActPhase`、`ObservePhase`、`FinalizePhase`、`ReActIteration`、`ConversationAssembler` 或 `ContextDebugEmitter` 的既有引擎回引。
- 不迁移 `AgentEngine.MsgRef`，不把所有嵌套数据类型搬迁扩大进本切片。
- 不新建 Steer 端口；现有 `com.ragagent.agentengine.api.SteerSink` 已是正确边界。
- 不改变公开 URL、HTTP／业务错误契约、事件线格式、消息包装文本、持久化／重试语义和 ReAct 调用时序。
- 不通过更新 Golden、放宽架构断言、删除测试或增加宽泛例外来消除失败。
- 不修改用户级 Maven／Docker／Testcontainers 配置，不升级 Spring Boot／Flyway，不引入新框架。
- 未经发起者明确许可，不停止或重启 8083 服务，不执行真实外部模型调用。
- 每个 WP 完成后先运行其目标测试；失败先定位本批差异，不继续堆叠后续重构。
- CI、真实 E2E、 skipped 和环境限制必须如实披露；未运行不等于通过。

## 4. 重点文件地图

| 关注点 | 文件 |
|---|---|
| 第二批原方案及结果回写 | `docs/blueprint/plans/2026-11-29-second-batch-session-qa-execution.md` |
| QA 阶段执行 | `backend/app/src/main/java/com/ragagent/session/service/QaPipelineRunner.java` |
| QA 计划装配 | `backend/app/src/main/java/com/ragagent/session/service/QaExecutionPlanAssembler.java` |
| QA 兼容门面 | `backend/app/src/main/java/com/ragagent/session/service/SessionKnowledgeQaService.java` |
| QA 装配表征 | `backend/app/src/test/java/com/ragagent/session/service/SessionKnowledgeQaPipelineSelectionCharacterizationTest.java` |
| QA 事件表征 | `backend/app/src/test/java/com/ragagent/session/service/SessionKnowledgeQaEventLoopCharacterizationTest.java` |
| QA 搜索表征 | `backend/app/src/test/java/com/ragagent/session/service/SessionKnowledgeQaSearchKnowledgeCharacterizationTest.java` |
| 真实 PG 引用统计 | `backend/app/src/test/java/com/ragagent/persistence/PostgresTenantIsolationIT.java` |
| HTTP 错误载体 | `backend/framework/src/main/java/com/ragagent/framework/error/AppError.java` |
| Steer 协作者 | `backend/agent-engine/src/main/java/com/ragagent/agent/SteerIntake.java` |
| 引擎装配与包内 drain 委托 | `backend/agent-engine/src/main/java/com/ragagent/agent/AgentEngine.java` |
| 两个 ReAct drain 调用点 | `backend/agent-engine/src/main/java/com/ragagent/agent/ReActIteration.java` |
| Steer 现有端口 | `backend/agent-engine/src/main/java/com/ragagent/agentengine/api/SteerSink.java` |
| 注入事件载荷 | `backend/agent-engine/src/main/java/com/ragagent/agentengine/api/UserMessageInjectedData.java` |
| 现有引擎测试夹具 | `backend/agent-engine/src/testFixtures/java/com/ragagent/agent/Engine46bStubSupport.java` |
| 建议新增直接表征 | `backend/agent-engine/src/test/java/com/ragagent/agent/SteerIntakeCharacterizationTest.java` |
| 现有引擎 Golden 回放 | `backend/app/src/test/java/com/ragagent/agent/EngineRecordingTest.java` |
| A18 架构棘轮 | `backend/app/src/test/java/com/ragagent/arch/ArchitectureRulesTest.java` |
| PG 报告硬门槛 | `scripts/dev/verify-pg-tenant-isolation-reports.py` |
| 测试汇总 | `scripts/dev/test-summary.py` |

---

## WP0：保护基线并确认改造面

### 执行清单

- [ ] 记录 `git status --short --branch`、`git rev-parse HEAD`、最近提交和暂存区状态。
- [ ] 若工作区非干净，列出已有文件及归属；不得把执行前差异纳入本批，也不得清理它们。
- [ ] 用源码搜索确认 `SteerIntake` 的全部构造点和 `drainSteerMessages` 的全部调用点。
- [ ] 调用点清单必须包含三处：`ReActIteration` 的轮首 drain、收束前 drain，以及 `AgentEngine` 的包内测试／跨段委托。
- [ ] 确认 `AgentEngine` 构造后仍可通过 `setSteerSink` 替换或清空 sink。
- [ ] 确认 `AgentEngine.MsgRef` 当前只有可变 `items` 引用及构造器，本批保留该数据形状。
- [ ] 阅读 `SteerSink` 契约：空持久化 ID 表示失败，事件保持待处理并允许下一次 drain 重试。
- [ ] 阅读现有 `Engine46bStubSupport.FakeSteerSink` 与 `EngineRecordingTest.steerDrain`／`steerLoopEndInject`，复用可复用部分，不另造真实模型依赖。

### 验收条件

- 基线 HEAD、已有差异和本批文件边界有记录。
- 三个 drain 调用点均已登记，无漏改。
- WP0 不修改生产代码。

---

## WP1：第二批行为与证据收尾

### A. 恢复阶段耗时统计顺序

`QaPipelineRunner` 当前在 `windows.endIfWindowClosed(...)` 之前计算 `stageDuration`，旧实现是在进度收尾之后计算。将顺序恢复为：

```java
PluginError err = eventManager.trigger(eventType, chatManage);
windows.endIfWindowClosed(eventType, lastRetrievalStage, err);
long stageDuration = System.currentTimeMillis() - stageStart;
```

要求：

- [ ] 只移动耗时计算的位置，不改变进度开始／结束条件、Span finish、取消、fallback 和异常分支顺序。
- [ ] 将这一项在结果中标记为**观测正确性修正**，不要声称所有改动都绝对无行为差异。
- [ ] 复用现有进度窗口和阶段 Span 表征，不添加 `sleep`、耗时下限或依赖墙钟速度的脆弱断言。
- [ ] 该相对顺序由逐行 diff 和代码复核保证；现有测试继续保护进度与 Span 的事件语义。

### B. 保留并登记 setup Span 的有意顺序偏差

当前顺序是：

```text
QaExecutionPlanAssembler 完成 qa.setup.finish(...)
→ SessionKnowledgeQaService.knowledgeQA 调 SessionLookupScope.mark()
→ CANCEL_PROBE.set(...)
→ Runner 执行
```

旧实现的 mark 先于 setup Span 收尾。本批**保留当前顺序**：

- [ ] 在第二批方案的“实施结果／有意偏差”中明确记录该差异。
- [ ] 记录理由：`qa.setup` 只描述请求装配，会话查询作用域从事件处理入口开始；同时保持 `SessionLookupScope` 的唯一属主在门面／控制器，不把观测对象塞进执行计划。
- [ ] 可在 `SessionKnowledgeQaService.knowledgeQA` 的现有注释中补一句有意顺序说明；只改注释，不改逻辑。
- [ ] 不得为恢复旧顺序引入 finish 回调、把 Span 放进 `QaExecutionPlan`，或移动 `SessionLookupScope` 的设置／清理属主。

### C. 补两个主流程的首事件前 freeze 表征

两个主流程是 `knowledgeQA` 和 `searchKnowledge`。

- [ ] 在 `SessionKnowledgeQaPipelineSelectionCharacterizationTest` 的首事件记录点，断言进入第一个 Pipeline 事件时请求段已 freeze。
- [ ] 在 `SessionKnowledgeQaSearchKnowledgeCharacterizationTest` 做同样的首事件断言。
- [ ] `ChatManage` 没有公开 frozen 查询面时，使用请求段 setter 的受控 mutation 探针：已 freeze 应抛 `IllegalStateException`；探针必须发生在第一次 `onEvent` 内，不能只在主流程结束后检查。
- [ ] 若探针意外修改成功，测试必须失败，并尽量恢复原值，避免次生失败掩盖首因。
- [ ] 不为测试方便给 `ChatManage` 新增公开状态位或放宽 freeze。

### D. 补取消与 SEARCH_NOTHING 同阶段的优先级表征

在 `SessionKnowledgeQaEventLoopCharacterizationTest` 增加一个通过真实 `knowledgeQA` 入口注入取消探针的用例：

- [ ] 首个事件同时返回 `PluginError.SEARCH_NOTHING`，取消探针已经置位。
- [ ] 断言抛出 `RuntimeException("context canceled")`。
- [ ] 断言只执行首阶段，后续事件不触发。
- [ ] 断言没有执行 fallback 答案收尾；可通过首事件捕获的 `ChatManage` 没有 fallback `ChatResponse`、且没有 fallback 终态事件来证明。
- [ ] 保持 `CANCEL_PROBE` 的 finally 清理和测试后的 ThreadLocal／interrupt 清理。

该测试钉住“取消优先于检索无结果 fallback”，不是重新定义优先级。

### E. 补搜索异常 HTTP 状态断言

在 `SessionKnowledgeQaSearchKnowledgeCharacterizationTest.pipelineErrorBecomesQaPipelineFailed500` 的现有业务码断言之外，增加：

```java
assertThat(((BizException) e).appError().httpCode()).isEqualTo(500);
```

`AppError` 的实际 record 访问器是 `httpCode()`，不是 `httpStatus()`。保留原业务码和后续阶段不触发断言。

### F. 补“标签存在但零引用”的批量直测

`PostgresTenantIsolationIT.repositoryBatchCountReferencesMergesAndZeroFills` 已覆盖缺失 ID、跨租户 ID 和软删后的零值，但批量主用例尚未把“数据库中确实存在、当前零引用”的标签放进同一次入参。

- [ ] 新增一个 `tagZero`，使用 `seedTag` 真正写入 tenant A／kbA，不创建知识或 Chunk 关系。
- [ ] 将 `tagZero` 加入同一次 `batchCountReferences` 入参和 keySet 断言。
- [ ] 断言 `batch.get(tagZero)` 非 null 且等于 `KnowledgeTagReferenceCount.ZERO`。
- [ ] 保留缺失、跨租户、重复 ID、合并计数等现有断言，不用新场景替换旧场景。
- [ ] 除非测试暴露独立缺陷，否则不修改 Repository 生产代码。

### G. 回写第二批结果并清理文档空白

- [ ] 在 `2026-11-29-second-batch-session-qa-execution.md` 末尾追加“实施结果与审查结论”，写明已完成项、上述测试证据和未运行边界。
- [ ] 修正旧口径：第一批 4449 是 app 模块数；第二批 app 为 4487，五模块合计为 5504。
- [ ] 写明全量 2 个环境性跳过的具体测试和原因，不写成“全量零跳过”。
- [ ] 写明 CI 和真实模型／检索 E2E 尚无通过证据。
- [ ] 写明 setup Span 的有意顺序偏差和 stageDuration 收尾修正。
- [ ] 清理该方案头部引用行等处的行尾空格；不全仓格式化 Markdown，不重写历史方案主体。

### WP1 验收

- 四项新增／加强表征均直接命中目标行为。
- stageDuration 顺序恢复，setup Span 只增加有意偏差说明。
- 第二批目标测试通过，PG 23 条及新增场景在 WP5 复验。
- 第二批执行结果已回写，CI／E2E 未运行边界明确。

---

## WP2：SteerIntake 前置行为表征

### 目标与位置

新增 `backend/agent-engine/src/test/java/com/ragagent/agent/SteerIntakeCharacterizationTest.java`。

- 主表征通过现有包内入口 `engine.drainSteerMessages(state, messagesRef, sessionId, messageId)` 驱动；该入口签名本批不变，因此生产改造前后测试主体无需改调用方式。
- 使用 `Engine46bStubSupport.newEngine`、`StubChat` 和可复用的事件构造助手，不调用真实 LLM。
- 对现有 `FakeSteerSink` 不能表达的 poll 异常、null 返回、逐事件持久化结果和参数记录，在新测试内定义窄替身；不要为了单测改变共享 Fake 的既有 Golden 语义。
- 以下测试必须先对**未改生产代码**运行并通过。若当前实现本身与契约不符，暂停 WP3，单独报告缺陷和最小修复建议。

### 必测矩阵

| 场景 | 必须钉住的行为 |
|---|---|
| null sink | 返回 0；不 poll、不追加消息、不写 pending、不发事件 |
| poll 参数 | `sessionId`、`messageId` 原样传入，`lastOffset` 恒为 0 |
| poll 抛 RuntimeException | 不向外抛；记录现有警告路径并返回 0，无其他副作用 |
| poll 返回 null／空列表 | 返回 0，无其他副作用 |
| 内容净化 | 先做 CRLF／CR → LF，再 trim；纯空白事件跳过；缺键／非字符串内容按空串处理 |
| 持久化参数 | 传入净化后的 content、steerId、同一 `mentionedItems` 对象和 channel；session／message ID 不变 |
| 持久化返回 null／空串 | 不追加消息、不写 pending、不发注入事件；继续处理后续事件 |
| 多条部分失败 | 成功项继续注入，返回成功条数；失败项不因引擎侧追加／发事件而伪装成功 |
| 持久化抛 RuntimeException | 保持向外传播；不得借重构改成与 poll 一样吞异常并返回 0 |
| 成功副作用顺序 | 持久化 → 模型消息追加 → pending 初始化／追加 → `EVENT_USER_MESSAGE_INJECTED` → 计数增加 |
| pending 已有值 | 在原列表后追加，不清空此前 ID |
| 注入事件 | 类型、sessionId 和 `UserMessageInjectedData(steerId, content, messageId, userMessageId)` 四字段一致 |
| sink 晚绑定 | 引擎构造后设置 sink A，再换 sink B，再设 null；每次 drain 使用当时 sink，不能固化构造时状态 |
| 第二次 drain | 由 sink 的消费标记／重试契约决定，不新增引擎侧 offset 或消费 Set |

### 顺序测试的实现要求

- 使用共享顺序记录连接 sink 的 `persistSteerMessage`、消息列表的 `add`、pending ID 列表的 `add` 和事件处理器。
- 为精确区分“消息追加”和“pending 追加”，可使用测试内的记录型 `ArrayList`，并让 state 预先持有一个记录型 pending 列表；预期顺序为 `persist → messages.add → pending.add → event`。
- 另保留一个 null pending 用例验证初始化后的 ID 内容。
- 事件回调中同时记录消息和 pending 快照，证明事件发出时两者均已可见。
- 不依赖日志文本、线程 sleep 或真实模型来证明顺序。

### 包装文本逐字保护

对成功注入的模型消息断言完整文本，不只是 `contains(content)`：

```text
<steerMessage>
{净化后的内容}
</steerMessage>
<continueTask>
This is guidance for the task in progress. Apply it and continue unfinished work unless the user explicitly changes or cancels the task.
</continueTask>
```

持久化原文与事件载荷使用净化后的 content，不带上述包装；模型消息角色仍为 `user`。

### WP2 验收

- 新增表征在当前生产实现上全绿。
- `EngineRecordingTest` 既有 steer Golden 不需要更新。
- 测试覆盖失败继续、异常传播、事件载荷和晚绑定，而非只有一条 happy path。
- WP2 尚未修改 `SteerIntake`、`AgentEngine` 或 `ReActIteration` 生产代码。

---

## WP3：SteerIntake 窄依赖生产改造

### 目标形状

`SteerIntake` 只持有 `EventBusInterface`，不再持有 `AgentEngine`：

```java
final class SteerIntake {

    private final EventBusInterface eventBus;

    SteerIntake(EventBusInterface eventBus) {
        this.eventBus = eventBus;
    }

    int drainSteerMessages(SteerSink steerSink, AgentState state,
            AgentEngine.MsgRef messagesRef, String sessionId, String messageId) {
        // 原行为保持不变
    }
}
```

参数顺序可按上述形状实施；不得再把整个引擎藏进 Supplier 或其他上下文对象。

### 生产修改清单

- [ ] `SteerIntake` 删除 `private final AgentEngine engine` 及整引擎构造器。
- [ ] 增加 `EventBusInterface` 和现有 `SteerSink` import，事件发布改为使用自己的 `eventBus` 字段。
- [ ] 方法入口先判显式参数 `steerSink == null`；poll 和 persist 都只使用这一次调用传入的同一个 sink。
- [ ] `AgentEngine` 装配改为 `new SteerIntake(eventBus)`；此时构造器已把 null eventBus 归一为实际 `EventBus`，保持现有非空语义。
- [ ] `AgentEngine.setSteerSink` 保持原实现，不新增第二份 sink 字段，不把 sink 移入 `SteerIntake`。
- [ ] `AgentEngine` 包内委托改为传入当前 `steerSink`，公开／包内委托自身的签名保持不变。
- [ ] `ReActIteration` 轮首调用点传入当时的 `engine.steerSink`。
- [ ] `ReActIteration` 收束前调用点也传入当时的 `engine.steerSink`。
- [ ] 保留 `AgentEngine.MsgRef` 参数及其 `items` 数据形状，不顺手做全仓类型迁移。
- [ ] 更新 `SteerIntake` 类头注释：它是可窄装配的协作者，sink 由调用方按 drain 提供；删除“不得独立实例化”的旧描述。

### 明确禁止的实现

- 禁止 `new SteerIntake(this)` 继续存在。
- 禁止构造时把当前 sink 固化为 `SteerIntake` 字段，否则后续 `setSteerSink` 会失效。
- 禁止用 `() -> engine.steerSink`、`Supplier` 捕获 `this` 或其他隐蔽回引规避 A18。
- 禁止在 `AgentEngine` 和 `SteerIntake` 各存一份 sink，形成双状态属主。
- 禁止把 persist 异常一并 catch，禁止为 null eventBus 新增保护，禁止改变空 ID 的重试语义。
- 禁止调整 poll offset、消费标记、事件包装、计数和 ReAct 中压缩／assistant 消息／drain 的相对位置。

### 重构后新增窄装配测试

在 `SteerIntakeCharacterizationTest` 增加一个直接用 `new SteerIntake(eventBus)` 的测试：

- 只传事件总线，drain 时传测试 sink、state、`MsgRef` 和 ID。
- 验证一次成功注入及事件，不创建完整 `AgentEngine`。
- 该测试用于证明依赖已真正收窄；WP2 的主表征仍继续经原引擎入口运行，防止装配层回归。

### WP3 验收

- `SteerIntake.java` 不再出现 `AgentEngine` 字段或构造器回引。
- 三个调用点全部编译并传入当前 sink。
- WP2 表征逐条通过，测试主体未因生产搬迁改写。
- 既有 `EngineRecordingTest` 的 steer 用例和 Golden 不变且通过。
- sink A → B → null 的晚绑定测试通过。

---

## WP4：收紧 A18 棘轮基线

在 `backend/app/src/test/java/com/ragagent/arch/ArchitectureRulesTest.java`：

- [ ] 从 `AGENT_ENGINE_BACKREF_BASELINE` 只删除 `com.ragagent.agent.SteerIntake`。
- [ ] 基线由 9 条降为 8 条；更新 A18a 注释中的数量、分类和 `SteerIntake` 描述。
- [ ] 保留合法的 `AgentEngineHandleAdapter`，不把它误删或误判为非法协作者。
- [ ] 保留其他 7 个候选：Act、Think、Observe、Finalize、ReActIteration、ConversationAssembler、ContextDebugEmitter。
- [ ] 保持 ratchet 的 stale 检测和扫描范围，不新增排除包、通配豁免或空扫通过逻辑。
- [ ] 若 A18 仍命中 `SteerIntake`，回查字段／构造器及是否产生隐蔽引擎依赖，不得重新加入基线。

### WP4 验收

- A18 实际通过，且基线确实减少一条。
- 架构测试仍准确描述剩余回引，不宣称 AgentEngine 状态所有权已全部完成。

---

## WP5：目标与全量验收

### A. AgentEngine 目标测试

```bash
mvn -pl backend/agent-engine -am test \
  -Dtest='SteerIntakeCharacterizationTest,AgentEngineNullContextTest,AgentEngineFailureTerminalTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

要求新表征和现有引擎基本生命周期测试均通过，无 skipped。

### B. 第二批与引擎集成目标回归

```bash
mvn -pl backend/app -am test \
  -Dtest='SourceRootsTest,ArchitectureRulesTest,PackageRestructureBoundaryTest,TenantCatalogContractTest,KnowledgeTagRelationTenantTest,DomainCodeMessagesTest,OpenApiExportTest,SessionKnowledgeQaKbScopeTest,SessionKnowledgeQaServiceAgentModeTest,SessionQaResolutionSearchTargetsTest,SessionQaResolutionOverridesTest,QaTurnExecutorNormalFailureTest,PipelineLifecycleRecordingTest,PipelineCoreRecordingTest,SearchRecordingTest,SessionKnowledgeQaPipelineSelectionCharacterizationTest,SessionKnowledgeQaEventLoopCharacterizationTest,SessionKnowledgeQaSearchKnowledgeCharacterizationTest,EngineRecordingTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

如 WP3 新测试未在 A 命令所在模块实际执行，必须把它显式加入可复现命令；不得因 `-Dtest` 跨模块匹配而静默漏跑。

### C. 全量 Maven

```bash
mvn clean verify
python3 scripts/dev/test-summary.py
```

要求：

- `BUILD SUCCESS`，0 失败、0 错误。
- 分别报告 app 和五模块合计，不沿用旧数字冒充本批结果。
- 两个已知环境性跳过若仍出现，逐条列出并解释；新增 skipped 必须单独审查。
- 本批预期无 OpenAPI／Golden 快照变化；若出现，先证明必要性，不得直接更新接受。

### D. 真实 PostgreSQL 与报告硬门槛

```bash
RAGAGENT_PG_IT=true mvn -pl backend/app \
  -Dit.test='PostgresTenantIsolationIT,PostgresTenantLineAutoIT' \
  failsafe:integration-test failsafe:verify

python3 scripts/dev/verify-pg-tenant-isolation-reports.py
```

要求：

- 两类 IT 报告均存在，tests>0，0 失败、0 错误、0 跳过。
- 完整迁移实际执行；按日志报告迁移数和最高版本，不凭历史数字硬写。
- 新增“已存在但零引用”场景实际执行。
- Docker 不可用时标记阻塞，不得用跳过来完成本批。

### E. 差异与空白检查

```bash
git diff --check
git status --short
```

另检查本批实际改动文件，确认没有全仓格式化、快照重写、无关生产修改或用户已有差异被覆盖。

### F. CI 与真实 E2E 边界

- 未获提交／推送授权时，明确写“CI 未运行”，不能根据本地绿构建推断 GitHub 通过。
- 真实模型／检索 E2E 未运行时明确写“未运行”，本批最多声明“结构改造与本地自动化验收完成”。
- 不重启 8083；若后续需要手工运行时验证，另行取得发起者许可。

---

## WP6：结果回写与执行 Agent 回报

### 文档回写

- 在本文件末尾追加实际执行结果、命令、报告数字和剩余风险。
- 第二批原方案的结果回写按 WP1 完成；不要把本批新结果伪装成当时已经运行过的证据。
- 记录新增测试数量以实际报告为准，不写死预期总数。

### 最终回报格式

```text
1. 总体状态
   - 完成 / 部分完成 / 阻塞
   - 起始 HEAD、最终 HEAD、工作区与既有差异保护情况

2. 第二批收尾
   - stageDuration 顺序修正
   - setup Span 有意偏差登记
   - freeze、取消优先级、httpCode、批量零引用表征
   - 第二批结果文档回写情况

3. SteerIntake 前置表征
   - 测试文件、场景数、改造前通过证据
   - 未覆盖场景及理由

4. 生产结构变化
   - 删除的 AgentEngine 字段／构造器回引
   - EventBusInterface 持有方式与 SteerSink 显式参数
   - AgentEngine 委托及两个 ReAct 调用点
   - 晚绑定验证结果

5. 架构防回退
   - A18 基线 9 → 8 的实际结果
   - 保留条目和未处理范围

6. 行为或正确性变化
   - 默认只有已声明的 stageDuration 观测修正
   - 如有其他变化，单独列缺陷、最小修复和测试

7. 测试证据
   - 每条目标命令及实际通过／失败／错误／跳过数
   - mvn clean verify、五模块汇总
   - PG 迁移与报告脚本结果
   - git diff --check 结果

8. 未运行与剩余风险
   - CI 状态
   - 真实模型／检索 E2E 状态
   - 环境限制、8083 旧产物、Flyway PG17 警告

9. 文件变更
   - 生产代码、测试、文档分别列出
```

## 5. 风险停止条件

出现以下任一情况，暂停受影响工作并先回报：

1. 执行前基线已有无法解释的测试失败或工作区差异无法安全区分。
2. WP2 表征揭示当前 Steer 行为与既有契约不一致，需要额外正确性修复。
3. 为移除回引必须改变 `setSteerSink` 晚绑定、事件顺序、持久化重试或 ReAct 时序。
4. 表征只能依靠真实模型、sleep、日志匹配或放宽断言才能通过。
5. A18 只有重新加入 `SteerIntake` 或扩大豁免才能变绿。
6. PostgreSQL 测试出现跨租户泄漏、迁移异常、报告缺失或跳过。
7. 需要更新 Golden／OpenAPI、重启用户服务、修改用户级环境或提交／推送才能继续。

## 6. 本批完成定义

只有同时满足以下条件，才能标记本批实施完成：

1. 第二批 stageDuration 收尾顺序已修正，setup Span 顺序作为有意偏差登记。
2. 两个 QA 主流程首事件前 freeze、取消优先级、搜索 HTTP 500、批量已存在零引用均有直接测试。
3. 第二批实施结果与真实测试口径已回写，相关文档无行尾空白问题。
4. SteerIntake 前置表征先在旧生产实现上通过，覆盖失败、重试、顺序、事件和晚绑定。
5. `SteerIntake` 不再持有或构造接收 `AgentEngine`，只持有 `EventBusInterface`。
6. 当前 `SteerSink` 在每次 drain 显式传入，三处调用点完整，未引入双属主或隐蔽回引。
7. `AgentEngine.MsgRef`、包装文本、异常传播、pending／重试和 ReAct 顺序保持不变。
8. A18 基线只删除 `SteerIntake`，由 9 条收紧到 8 条，其他回引不在本批扩大处理。
9. 目标测试、全量 Maven、真实 PG、报告脚本和差异检查实际运行并如实通过；所有 skipped 有解释。
10. CI 与真实 E2E 状态明确披露，未重启 8083，未自行提交／推送。

---

## 7. 实际执行结果（2026-11-29 收官回写）

### 7.1 总体状态：完成

- 起始 HEAD `02d5dfa5d`（工作区干净，仅本方案文档未跟踪）；最终工作区=本批 10 改 + 2 新增文档/测试，未提交未推送。
- 全部 WP 依序完成；无范围外修改，无全仓格式化，无既有差异被覆盖。

### 7.2 第二批收尾（WP1）

- stageDuration 顺序已恢复（trigger → 进度窗口收尾 → 取耗时），逐行 diff 复核，未动取消/fallback/Span 分支顺序；在结果中标注为观测正确性修正。
- setup Span 顺序偏差按方案保留并在门面注释以现在时登记；迁移史说明按守卫指引留在本节与第二批方案 §8.3（C1/叙事棘轮曾抓出两处注释，已改写）。
- 新增表征：两主流程首事件前 freeze（`ChatManage.setQuery` 探针，freeze 后抛 "request segment is frozen"）×2、取消探针+首事件 SEARCH_NOTHING 优先级 ×1（经真实 knowledgeQA 入口）；`pipelineErrorBecomesQaPipelineFailed500` 增加 `appError().httpCode()==500` 断言；PG 批量直测新增"已存在但零引用"标签（tagZero 进同一次入参与 keySet 断言）。
- QA 表征 34→37 条；第二批方案文档结果回写完成、行尾空白清零。

### 7.3 SteerIntake 首切片（WP2～WP4）

- **WP2 前置表征**：`SteerIntakeCharacterizationTest` 16 条在**未改生产代码**的实现上全绿（构造点/调用点核对：`AgentEngine:226` 构造 + `AgentEngine:341` 包内委托 + `ReActIteration:125/292` 两处 drain；无漏改）。
- **WP3 生产改造**：`SteerIntake` 删 `AgentEngine` 字段与构造回引，只持 `EventBusInterface`；`drainSteerMessages(SteerSink, AgentState, MsgRef, sessionId, messageId)` 显式接收当时 sink；`AgentEngine` 构造改 `new SteerIntake(eventBus)`（null 归一保持）、包内委托与两处 ReAct 调用点传 `engine.steerSink`；`setSteerSink` 原实现未动，无双属主。窄装配用例（`new SteerIntake(bus)` 直连）随改造新增，矩阵 16→17 条。
- **WP4**：A18 基线 9→8（仅删 `com.ragagent.agent.SteerIntake`，注释同步更新）；A18 实跑通过且无"基线失效"。
- 未触碰 ThinkPhase/ActPhase/ObservePhase/FinalizePhase/ReActIteration/ConversationAssembler/ContextDebugEmitter 的既有回引；`MsgRef` 数据形状未动；包装文本、异常传播、pending/重试、ReAct 时序未变（WP2 表征逐条对证）。

### 7.4 测试证据（实际命令与数字）

- WP5-A：`mvn -pl backend/agent-engine -am test -Dtest='SteerIntakeCharacterizationTest,AgentEngineNullContextTest,AgentEngineFailureTerminalTest'` → **20/0/0/0**。
- WP5-B：app 目标套件（第二批 18 类 + `EngineRecordingTest`）→ **141/0/0/0**；既有 steer Golden 未更新未失败。
- WP5-C：`mvn clean verify` → BUILD SUCCESS；app **4490** 条 / 五模块合计 **5524** 条，0 失败 0 错误；skipped=2 均为既有环境性跳过（`RemoteApiChatTest.liveRemoteApiChat` 缺 API Key；`JiebaTokenizerDiffTest.sdkTokenizeMatchesGo` 缺停用词文件），无新增 skipped。
- WP5-D：`RAGAGENT_PG_IT=true` 两类 IT → 20+3 全部执行、0 失败 0 错误 0 跳过（完整迁移实际执行）；`verify-pg-tenant-isolation-reports.py` exit=0；新增"已存在但零引用"场景计入执行数。
- WP5-E：`git diff --check` exit=0。
- 本批执行中踩到并已修正：`-pl backend/app` 无 `-am` 时 ArchUnit 从 ~/.m2 旧快照扫描（A18 假红），改 `-am` 后真实；agent-engine spotless 格式违规一次，`spotless:apply` 修复；主码注释日期戳/迁移叙事两处被守卫抓出，改写为现在时。

### 7.5 未运行与剩余风险

- **CI 未运行**：未获推送授权，本地提交仅到 `02d5dfa5d`+本批未提交差异，GitHub 无实跑证据。
- **真实模型／检索 E2E 未运行**：本批最多声明"结构改造与本地自动化验收完成"。
- 8083 服务本批未重启（按契约）；Flyway 对 PG 17.9 的支持警告维持原状，未升级依赖。
- 剩余 8 条 A18 基线（Act/Think/Observe/Finalize/ReActIteration/ConversationAssembler/ContextDebugEmitter/AgentEngineHandleAdapter）是后续状态所有权重构的既有范围，本批不扩大处理。
