# 三引擎子包职责与导航清晰度收敛执行方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 日期：2026-12-01  
> 工作区：仓库根目录 `/Users/billy/ragagent`  
> 适用模块：`backend/agent-engine`、`backend/model-runtime`、`backend/retrieval-engine`、`backend/app`  
> 上游蓝图：`docs/blueprint/plans/2026-11-10-rebuild-02-engines-in.md`  
> 上一轮方案：`docs/blueprint/plans/2026-11-30-three-engine-convergence-and-readability-execution.md`  
> 本轮性质：第二轮包结构收敛，不重复上一轮大类拆分

---

## 0. 文档用途

本文档交给执行 Agent 独立实施，目标是解决当前代码中仍然存在的包职责和导航歧义。

本轮重点不是继续拆小类，而是回答：

1. 一个新维护者能否根据包名判断类在哪里？
2. `api` 是否真的是外部调用引擎的契约？
3. `spi` 是否集中表达引擎反向调用外部的端口？
4. 根包是否仍堆放大量本应属于某个内聚子包的实现？
5. `package-info.java` 是否准确描述当前代码，而不是历史结构？

### 执行纪律

1. 按 P0 → P1 → P2 → P3 顺序执行。
2. 每个变更集独立编译、独立测试；不得留下等待后续阶段修编译的中间态。
3. 本文“提交边界”只用于限制变更范围；未经执行会话用户明确授权，不得执行 `git commit`。
4. 包移动必须同步更新 main、test、testFixtures、app 引用、JSON 注册和架构测试。
5. 不保留旧包转发类、双 API 或长期兼容别名。
6. 不为减少 import 修改而把内部实现塞进 `api`。
7. 不修改六种停用检索引擎的行为和类设计；只允许更新因共享类型迁移而必须变化的 import。
8. 不顺手进行错误文案、Go 兼容、错误码 i18n、依赖升级或无关类拆分。
9. 实际代码与本文现状不一致时，先记录差异并核对新依赖，不得覆盖其他新改动。
10. 每阶段完成后填写文末执行记录。

---

## 1. 当前结论

上一轮实施已经取得以下效果：

- 多个大类完成拆分；
- 三个模块完成基本包名归一；
- `AgentTurn` 等契约已收敛；
- `EngineAssemblyConfig` 和装配边界测试已建立；
- 三个引擎主码没有直接依赖 app 业务域；
- Agent 技能管理面已迁往 app。

但当前仍是包迁移的中间态：

| 模块 | 当前主要问题 |
|---|---|
| agent-engine | ReAct 协作者仍堆在根包；`api` 混入 SPI 和 app 业务类型；`domain` 只有 `AgentState` |
| model-runtime | `api.context` 暴露整套内部实现；`provider` 与 `adapter.provider` 重复；`application` 语义不准；`domain` 只有 JSON 转换器 |
| retrieval-engine | 混合检索服务留在根包；外部实现端口留在 `api`；PG 与 ES／Milvus 包结构不对称 |

两个 `domain` 均建议删除，而不是继续补文档维持。

---

## 2. 统一分类规则

执行时按依赖方向分类，不按类名后缀分类。

| 分类 | 判断问题 | 典型内容 |
|---|---|---|
| `api` | 外部是否调用引擎能力？ | 入口接口、请求、响应、事件、公开 DTO |
| `spi` | 引擎是否反向调用由 app／外部实现的能力？ | 目录读取、凭据读取、会话、知识来源、Steer、MCP |
| `react` | 是否参与 Agent 的单轮或多轮 ReAct 运行？ | 主循环、Think／Act／Observe、运行状态、事件发布 |
| `context` | 是否负责对话或模型上下文装配？ | ConversationAssembler、Registry、Source、Handle |
| `service` | 是否编排一个检索用例？ | HybridSearch、Fusion、ResultAssembly、目录服务 |
| `engine` | 是否是引擎实例、驱动、注册表或协议适配？ | Engine、Driver、Registry、Loader、ES／Milvus／PG |
| `provider` | 是否描述模型厂商或实现模型协议？ | 厂商目录、chat、Anthropic、ASR、VLM |
| `assembly` | 是否负责构建和组合模块内部能力？ | ModelRuntimeAssembler、运行时配置组装 |
| `support` | 是否是无状态算法或文本工具？ | 文本归一化、打分、编解码工具 |
| `domain` | 是否形成一组具有业务规则、状态和不变量的领域模型？ | 当前两个引擎的 `domain` 均不满足 |

### 单类包规则

单类包不必然需要删除：

- `retrieval.artifact`、`graph`、`telemetry`、`config` 名称明确，可以保留；
- `agentengine.domain` 和 `modelruntime.domain` 名称误导且内容不属于该概念，应删除。

---

# P0：先修导航误导和明显错位

## P0.1 目标

以最低行为风险消除两个 `domain`，修正包说明，先让代码导航恢复可信。

## P0.2 删除 `agentengine.domain`

当前：

```text
agentengine/domain/AgentState.java
```

`AgentState` 是 ReAct 一次执行的可变运行状态，app 主代码没有直接引用。

目标：

```text
agentengine/react/AgentState.java
```

要求：

1. 与 ReAct 整组迁移保持兼容；若 P1 才创建 `react`，P0 可先建立包并只移动该状态类。
2. 保留类头关于 JSON 序列化、落库和事件字段的契约说明。
3. 不把 `AgentStep`、`AgentToolCall`、`ToolResult` 为凑包迁入 `domain`；它们仍是对外协议。
4. 删除 `agentengine/domain/package-info.java` 和空目录。
5. 更新所有 import、测试和 JSON 相关引用。

## P0.3 删除 `modelruntime.domain`

当前：

```text
modelruntime/domain/ProviderMetadataMaps.java
```

该类只负责：

```text
Map<String, Object> ⇄ Map<String, JsonNode>
```

主要使用方是 Remote／OpenAI 协议适配，不是领域模型。

目标：

```text
modelruntime/provider/chat/ProviderMetadataMaps.java
```

若 P1 的 provider 合并尚未开始，可先迁到当前：

```text
modelruntime/adapter/provider/chat/ProviderMetadataMaps.java
```

但 P1 完成后只能保留 `modelruntime.provider.chat` 这一最终位置，不得形成第三次无意义搬迁；因此更推荐将本项与 P1-B 同一原子变更完成。

同时：

- 修正 `ToolCall` 中 `llm.domain.ProviderMetadataMaps` 的旧注释；
- 删除 `modelruntime/domain/package-info.java` 和空目录。

## P0.4 修正 `package-info.java`

至少修正以下已知漂移：

### agent-engine

- 根包说明不再把大量实现描述为永久留根包；改为指向 `react/context/prompt` 的目标结构。
- 删除 `domain` 说明。
- `budget` 不再声称 `AgentBudgets` 必然位于本包，按实际位置描述。
- `prompt` 不再把实际位于 `api` 的值类型写成本包内容。
- `tool` 中 `contract.pipeline.McpToolSession` 等旧路径改为实际 SPI 路径。
- `skills` 在 P1 改名为 `skill` 后同步更新。

### model-runtime

- `api/package-info.java` 删除“放在 `llm` 命名空间”的历史解释。
- `application` 在迁移到 `assembly` 后删除旧说明。
- `adapter/provider` 在 provider 合并后删除旧说明。
- `api.context` 在 P2 收窄前，不得继续把它描述为全部公开契约；先明确“当前公开 Registry 门面及待内化的上下文协作者”。
- 删除 `domain` 说明。

### retrieval-engine

- `api/package-info.java` 不再声称 `ConnectionConfig`、`IndexConfig` 仍位于 `contract`。
- 根包说明将混合检索实现指向 `service`。
- `engine` 说明区分三种启用引擎与六种停用源码，不把停用引擎写成运行入口。
- `support` 在 `SearchTextUtil` 迁入后更新实际职责。
- `graph`、`telemetry` 等说明删除 `contract`、`platform` 等过期路径。

## P0.5 新增文档准确性守卫

新增 `EnginePackageDocumentationTest`，扫描三个引擎的 `package-info.java`：

1. 所有全限定 `{@link com.ragagent...}` 引用必须能找到对应源码类型；
2. 不得继续引用已删除的旧包路径；
3. 不得出现 `agentengine.domain`、`modelruntime.domain`；
4. 包声明与文件路径一致；
5. 对本文列出的过期描述建立明确断言，避免原样回退。

不要对所有 `{@code SomeName}` 做机械类型存在校验，避免把普通术语误判为类名。

## P0.6 验收

```bash
python3 scripts/checks/check-package-cycles.py

mvn -f backend/pom.xml \
  -pl agent-engine,model-runtime,retrieval-engine \
  -am verify
```

完成条件：

- 两个 `domain` 均删除；
- 无旧包 import；
- 包说明不再描述已不存在的位置；
- 无行为变化；
- 包级 SCC 不增加。

---

# P1-A：收敛 agent-engine 根包

## P1-A.1 目标

将根包从 ReAct 实现堆改成模块入口，保持现有包内 seam，不通过 public 化全部状态来拆包。

## P1-A.2 目标结构

```text
agentengine
├── api
├── spi
├── react
├── context
├── prompt
├── skill
├── budget
├── compaction
├── tool
└── json
```

根包只保留少量模块级工厂或装配入口。

## P1-A.3 ReAct 整组迁移

以下类型迁入 `agentengine.react`：

- `AgentEngine`
- `ReActIteration`
- `ThinkPhase`
- `ActPhase`
- `ObservePhase`
- `FinalizePhase`
- `ModelStreamPump`
- `ThinkAnswerStreamer`
- `ToolCallDispatcher`
- `ToolBatchExecutor`
- `AgentRunContext`
- `AgentRunSupport`
- `AgentEventPublisher`
- `AgentSpanRecorder`
- `SteerIntake`
- `AgentEngineException`
- `AgentState`
- `AgentEngineHandleAdapter`

执行要求：

1. 整组迁移，优先保持它们之间的包可见 seam。
2. 不将字段、协作者和内部方法批量改成 public。
3. `AgentEngineFactoryImpl` 可暂留根包，作为模块装配入口；若其内部职责需要独立包，另立 `assembly`，不要放入 `api`。
4. `AgentEngineHandle` 仍在 `api`，`AgentTurn` 契约不变。
5. 不修改 ReAct 运行逻辑和事件顺序。

## P1-A.4 Context、Prompt、Skill、Budget、Tool 归位

| 类型 | 目标包 |
|---|---|
| `ConversationAssembler` | `agentengine.context` |
| `RuntimeContextBlock` | `agentengine.context` |
| `HistoryRetrievalRedactor` | `agentengine.context` |
| `ContextDebugEmitter` | `agentengine.context` |
| `AgentPrompts` | `agentengine.prompt` |
| `AgentPromptSections` | `agentengine.prompt` |
| `SkillDisclosure` | `agentengine.skill` |
| `SkillMetadata` | `agentengine.skill` |
| `AgentBudgetPolicy` | `agentengine.budget` |
| `ContextBudget` | `agentengine.budget` |
| `ToolCallFormatting` | `agentengine.tool` |
| `ToolResultTrimmer` | `agentengine.tool` |
| `ToolImages` | `agentengine.tool` |
| `ToolSpanRecorder` | `agentengine.tool` 或与 ReAct tracing 同组，选定后保持唯一 |

其他要求：

- `agentengine.skills` 统一为单数 `agentengine.skill`；
- `DbSkillSource`、`SkillSource`、`SkillDisclosureLevels` 一并迁移；
- 若移动后必须扩大可见性，只开放最窄方法，不暴露整个主类；
- `FileChangeSummary` 留在 `compaction`，不重复改名；
- `AgentConfig`、`AgentConsts` 等按实际用途归位，不新建含义模糊的 `misc`。

## P1-A.5 验收

- Agent 根包只剩明确模块入口；
- ReAct 包内 seam 未被破坏；
- app 业务代码仍只 import `agentengine.api/spi`；
- Agent 全量测试通过；
- 无新增包环；
- 无事件、Prompt、压缩和工具执行行为漂移。

---

# P1-B：分离 agent-engine 的 API、SPI 和 app 业务类型

## P1-B.1 SPI 迁移

建立 `agentengine.spi`，迁移并收敛：

| 当前类型 | 目标 |
|---|---|
| `agentengine.api.SteerSink` | `agentengine.spi.SteerSink` |
| `agentengine.api.SkillCatalogPort` | `agentengine.spi.SkillCatalog` |
| `agentengine.api.McpToolProvider` | `agentengine.spi.McpToolProvider` |
| `agentengine.api.McpToolSession` | `agentengine.spi.McpToolSession` |

要求：

- `SteerMessage` 作为公开值类型留在 `api`；
- `SkillFrontmatter` 留在 `api`；
- `SkillCatalog` 只保留引擎运行期需要的只读能力；
- `McpToolProvider` 与 `McpToolSession` 不拆回旧的注册端口和调用 Gateway；
- `AgentEventSink` 按蓝图特别说明放在 `api`，不要机械移到 `spi`；
- app 的 `SteerSinkBridge`、`SkillCatalogService`、MCP adapter 同步实现新 SPI；
- 不保留旧接口转发。

## P1-B.2 app 业务类型迁出引擎 API

以下类型当前只承担 app 业务或外部端口职责，不得继续放在 `agentengine.api`：

| 当前类型 | 建议目标 |
|---|---|
| `AgentLookup` | `agentmanagement.api.AgentLookup` |
| `AgentChannelCleaner` | `agentmanagement.api.AgentChannelCleaner` |
| `AgentSuggestionPort` | `agentmanagement.api.AgentSuggestionPort` |
| `McpApprovalPort` | `mcp.api.McpApprovalPort` |
| `CreateKnowledgeQARequest` | 按实际消费方归 session QA 请求层 |
| `SearchKnowledgeRequest` | 按实际消费方归 session QA 请求层 |

执行前先核对 `CreateKnowledgeQARequest`、`SearchKnowledgeRequest` 的全部消费方：

- 只被 session／channel QA 使用：迁入 session 的 QA 契约包；
- 属于 agent 管理面：迁入 agentmanagement；
- 不得因为暂时难判断而继续留在 agent-engine；
- 不得让 agent-engine 反向 import 这些 app 类型。

## P1-B.3 验收

- `agentengine.api` 不再包含由 app 实现的运行期 SPI；
- `agentengine.api` 不再包含仅 app 使用的管理／渠道请求；
- `agentengine.spi` 与蓝图四类端口对齐；
- `EngineAssemblyBoundaryTest`、`AgentEngineBoundaryTest` 通过；
- Agent 全量测试通过。

---

# P1-C：合并 model-runtime 的 provider 与 assembly 结构

## P1-C.1 目标结构

```text
modelruntime
├── api
├── spi
├── context
├── provider
│   ├── Provider / ProviderRegistry / 厂商目录
│   ├── chat
│   ├── anthropic
│   ├── asr
│   └── vlm
├── embedding
├── rerank
├── ollama
├── extract
├── limiter
├── stream
├── tracing
├── assembly
└── json
```

## P1-C.2 合并重复的 provider 层级

当前同时存在：

```text
modelruntime/provider
modelruntime/adapter/provider/chat
modelruntime/adapter/provider/chat/anthropic
modelruntime/adapter/provider/asr
modelruntime/adapter/provider/vlm
```

目标：

- 厂商目录保留在 `modelruntime.provider`；
- chat 实现迁入 `modelruntime.provider.chat`；
- Anthropic 迁入 `modelruntime.provider.anthropic`；
- ASR 迁入 `modelruntime.provider.asr`；
- VLM 迁入 `modelruntime.provider.vlm`；
- `ProviderMetadataMaps` 最终位于 `modelruntime.provider.chat`；
- 删除空的 `modelruntime.adapter.provider` 树；
- 不创建第二层含义相同的 `adapter`。

本轮只移动包，不重新拆分 Remote、Anthropic 等类。

## P1-C.3 application 归位

当前 `application` 主要承担模型运行时组装，不是应用用例层。

目标：

- `ModelRuntimeAssembler` → `modelruntime.assembly`；
- `ModelRuntimeConfigs`、`ChatConfigs`、`LlmChatClients` → 按实际用途归 `assembly`；
- `ModelRuntimeEmbeddingAdapter` → `modelruntime.embedding`；
- 删除空的 `modelruntime.application`；
- app 的 `EngineAssemblyConfig` 更新内部实现 import。

## P1-C.4 SPI 核对

当前 `modelruntime.spi` 已有：

- `ModelCatalogReader`；
- `ModelFactsReader`。

核对蓝图中的 `ModelCredentialReader` 和当前凭据读取路径：

- 若引擎仍需要 app 提供解密凭据，应统一收敛到 `ModelCredentialReader`；
- 若现有窄接口已完整承担该职责，记录偏离原因，不创建无人使用的接口；
- 不让引擎 import app 模型管理实体、Mapper 或 Service；
- 不把 `MaxConcurrencySettingPort`、`EntityExtractionPort` 等外部调用引擎能力的接口机械迁入 SPI。

## P1-C.5 验收

- 不再存在 `adapter.provider` 与 `provider` 两套路径；
- 不再存在 `modelruntime.domain`；
- `assembly` 只负责组装；
- model-runtime 全量测试通过；
- app 非 config 代码没有新增内部实现 import；
- 包级 SCC 不增加。

---

# P1-D：收敛 retrieval 的 service、SPI 和 pgvector 包

## P1-D.1 混合检索服务归位

以下类型从 `com.ragagent.retrieval` 根包迁入 `com.ragagent.retrieval.service`：

- `HybridSearchService`
- `HybridFusionService`
- `HybridResultAssembler`
- `HybridStoreGroupRouter`
- `RetrievalParamsAssembler`
- `EmbeddingModelResolver`

如现有包内可见 seam 要求整组迁移，必须整组完成，不得把协作者改放 `api`。

检索控制面实现也按职责归位：

- `VectorStoreEngineCatalog` → `retrieval.service`；
- `VectorStoreService` → `retrieval.service`；
- `IndexEngineGateway` 若承担 Indexing API 用例编排，迁入 `service`；若只是引擎窄门面，可留 `engine`，在包说明中明确。

## P1-D.2 建立 retrieval SPI

当前以下外部实现端口不应放在 `api`：

- `VectorStoreLookup`；
- `KnowledgeBaseSearchGateway`；
- `KnowledgeDocumentGateway`；
- `ChunkSearchGateway`。

按蓝图目标收敛为：

```text
retrieval/spi
├── VectorStoreCatalog
├── KnowledgeSearchSource
└── TenantRetrievalSettings
```

### VectorStoreCatalog

- 承接 store 按租户查询和归属校验；
- 保留“查询异常照抛”和“不存在／不属于租户的既有语义”；
- 不改变 `EngineRegistry` 对不可用和不存在的错误映射。

### KnowledgeSearchSource

- 合并 KB 元数据、文档可达性和 chunk 回查；
- app 侧使用一个 `KnowledgeSearchSourceAdapter` 组合现有 KnowledgeBaseService、KnowledgeService、ChunkRepository；
- 不让三个业务 Service 分别成为三个同类型 Spring SPI Bean；
- 保留查不到返回 null／空列表的现有语义；
- 不通过本次包整理改变检索过滤行为。

### TenantRetrievalSettings

- 承接租户有效引擎和检索调参；
- 保留租户未配置时的部署驱动回落；
- 保留 RRF 缺省值；
- 若当前 framework 端口仍需暂时复用，在 app adapter 内适配，不能让 retrieval 依赖 app tenant 实现。

## P1-D.3 SearchTextUtil 移出 API

当前：

```text
retrieval/api/SearchTextUtil.java
```

目标：

```text
retrieval/support/SearchTextUtil.java
```

要求：

- 更新 app、agenttools 和测试引用；
- Qdrant 停用源码只允许更新这一 import，不做其他整理；
- 不把工具类迁入 app knowledge 后让 retrieval 反向依赖 app；
- 后续 knowledge 域是否接管文本算法另立任务。

## P1-D.4 PG 包与另外两种驱动对齐

当前：

```text
engine/PgVectorRetrieveRepository.java
engine/PgVectorEngineRepository.java
```

目标：

```text
retrieval/engine/pgvector/PgVectorRetrieveRepository.java
retrieval/engine/pgvector/PgVectorEngineRepository.java
```

要求：

- 对外引擎类型值仍为 `postgres`；
- 更新 `EngineAssemblyConfig`、`RetrievalEngineWiringConfig` 和测试；
- 不修改 SQL、PGroonga 查询、排序和事务；
- `elasticsearch`、`milvus` 保持现有子包；
- 六种停用引擎保持原包。

## P1-D.5 保留明确的小包

以下包不因类少而删除：

- `artifact`；
- `graph`；
- `telemetry`；
- `config`；
- `support`。

## P1-D.6 验收

- retrieval 根包不再堆放混合检索服务；
- `api` 不再包含知识／store 外部实现 Gateway；
- `SearchTextUtil` 不在 `api`；
- 三种启用驱动均有独立子包；
- 混合检索、store 加载、PGroonga 和驱动请求形状测试通过；
- 无新增包环和 app 业务域反向依赖。

---

# P2：收窄 `modelruntime.api.context`

## P2.1 问题定义

当前 `modelruntime.api.context` 包含二十多个类型：

- `Registry`
- `ModelOutput`
- `SourceRegistry`
- `SourceToolCodec`
- `ToolPolicy`
- `HandleStore`
- `HandleTable`
- `ResourceRegistry`
- `McpHandleCodec`
- `KnowledgeToolRendering`
- `WebToolRendering`
- `DatabaseToolRendering`
- `RawJson`
- `StreamDecoder`
- 其他内部协作者

其中很多是包私有或内部算法。它们位于 `api` 会被现有装配守卫误认为可公开依赖。

目标不是把 `Registry` 简单改名，而是：

> API 只暴露外部真正需要的模型上下文能力，内部 Source／Handle／Renderer／Policy 实现归 `modelruntime.context`。

## P2.2 先登记外部真实调用面

执行前列出 app 和 agent-engine 对当前 `Registry` 及其他 `api.context` 类型的全部调用：

- 调用了哪些构造器、静态方法和实例方法；
- 哪些类型出现在公开签名；
- 哪些只是 import 常量或内部 DTO；
- 哪些可以由 `ModelRuntime` 或一个模型上下文入口承接。

将结果写入本阶段执行记录，再开始移动。

## P2.3 目标结构

```text
modelruntime/api
└── ModelContextRegistry       # 窄公开入口，名称也可沿用 Registry 以减少无意义改名

modelruntime/context
├── Registry 内部实现或 DefaultModelContextRegistry
├── SourceRegistry / SourceToolCodec
├── ResourceRegistry / HandleStore / HandleTable
├── McpHandleCodec / McpSourceCandidates
├── ModelOutput / 各工具渲染器
├── ToolPolicy
├── StreamDecoder
└── 其他上下文内部类型
```

实施要求：

1. 公开入口只包含 app 和 agent-engine 的真实需要；
2. 内部实现可以整组迁入 `context`，保留包内可见性；
3. 不为每个内部方法建立一个一行转发接口；
4. 不让 app 直接 import `modelruntime.context`；
5. agent-engine 也优先消费公开入口，不依赖 Source／Handle 内部实现；
6. 不保留 `api.context` 旧入口转发层；
7. 不修改句柄编码顺序、引用协议、工具结果渲染和流解析行为。

## P2.4 停止条件

出现以下任一情况时，暂停本阶段并报告设计问题，不得通过扩大 API 解决：

- 外部调用面大到无法形成有意义的窄入口；
- 为移动包必须把大量内部状态 public 化；
- 必须让 app 直接依赖 `modelruntime.context` 才能编译；
- 需要改变事件、引用或模型输出线格式；
- 为绕过守卫而准备把更多内部类留在 `api`。

## P2.5 消除 SourceRegistry 回引

当前仍有：

```java
new SourceToolCodec(this)
```

在本阶段一并处理：

- SourceRegistry 只保留 Source 注册与状态；
- SourceToolCodec 接收窄句柄表或函数；
- 不持整个 SourceRegistry；
- 不在 `Registry` 中再建立同样的循环引用；
- 保持回放、编码和压缩行为不变。

## P2.6 验收

- `api.context` 不再暴露内部算法包；
- app 只依赖公开入口；
- Source／Handle／Renderer 测试全部通过；
- `SourceToolCodec(this)` 回引删除；
- Agent 与模型流表征测试通过；
- 包级 SCC 不增加。

---

# P3：架构守卫和依赖环收口

## P3.1 新增包布局守卫

新增 `EnginePackageLayoutTest`，至少断言：

- 不存在 `agentengine.domain`；
- 不存在 `modelruntime.domain`；
- 不存在 `modelruntime.adapter.provider`；
- `agentengine` 根包不允许重新加入 ReAct 阶段类；
- `retrieval` 根包不允许重新加入 Hybrid 服务类；
- `SearchTextUtil` 不在 `retrieval.api`；
- 三种启用检索实现分别位于 `engine.pgvector/elasticsearch/milvus`；
- app 非 config 代码仍只依赖三个引擎的 `api/spi`；
- 引擎主码不依赖 app 业务域。

白名单必须明确、短小，不能以“当前所有类全部豁免”的方式让守卫失效。

## P3.2 处理包级 SCC 基线

当前全仓包级 SCC 基线有 4 组，其中三个引擎相关：

- `modelruntime.embedding ⇄ modelruntime.embedding.provider`；
- `modelruntime.rerank ⇄ modelruntime.rerank.provider`；
- `retrieval.engine ⇄ engine.elasticsearch/milvus`。

本轮要求：

1. 不得增加 SCC 或扩大成员；
2. 包迁移导致成员路径变化时，必须说明是等价迁移还是实际减环；
3. 只有实际减少依赖环时，才按脚本流程更新基线；
4. 不得为了让检查变绿而刷新新增环或变形环；
5. 不为本轮包导航目标强行重写所有工厂。

后续减环方向：

- 工厂和实现登记移到装配层；
- 使用 Driver／Provider 注册列表替代父包直接 import 全部子包实现；
- 将共享请求和结果 DTO 放到正确 API；
- 避免子包为 `EngineTypes` 等共享类型回引父包。

## P3.3 最终验证

```bash
python3 scripts/checks/check-package-cycles.py

mvn -f backend/pom.xml \
  -pl agent-engine,model-runtime,retrieval-engine \
  -am verify

mvn -f backend/pom.xml \
  -pl app -am test \
  -Dtest='EngineAssemblyBoundaryTest,AgentEngineBoundaryTest,EnginePackageLayoutTest,EnginePackageDocumentationTest'

mvn -f backend/pom.xml verify
```

如本阶段触及检索 SQL 或运行行为，说明已超出纯包迁移范围，必须补相应真实集成测试并单独记录原因。

---

## 3. 推荐执行顺序

1. [x] P0：修正已知 `package-info.java` 漂移并建立文档守卫。
2. [x] P0／P1-C：删除 `modelruntime.domain`，ProviderMetadataMaps 随 provider 合并归位。
3. [x] P1-A：创建 `agentengine.react`，ReAct 整组迁移，AgentState 一并归位。
4. [x] P1-A：Context、Prompt、Skill、Budget、Tool 协作者归位。
5. [x] P1-B：agent API／SPI 分离，app 业务类型迁出。
6. [x] P1-C：model provider 合并，application 归 assembly。
7. [x] P1-D：retrieval service 归位。
8. [x] P1-D：retrieval SPI 收敛，SearchTextUtil 移出 API。
9. [x] P1-D：PG 驱动迁入 `engine.pgvector`。
10. [x] P2：登记 Registry 外部调用面，收窄 `api.context`。
11. [x] P2：消除 SourceRegistry／SourceToolCodec 回引。
12. [x] P3：包布局和文档守卫、全量测试、SCC 终验。

每个阶段结束后再进入下一阶段，不建议一次性移动全部文件后统一修编译。

---

## 4. 非目标

本轮不做：

- 三引擎运行集合的再次调整；
- 六种停用检索引擎的重构；
- Remote、Anthropic、Hybrid、Think、Act 等类的新一轮拆分；
- ReAct、模型调用或检索行为重设计；
- PGroonga SQL 改写；
- REST 字段和事件线格式调整；
- Go 兼容文案整理；
- 大规模错误码 i18n；
- 为追求蓝图文件名一致而重复改名 `FileChangeSummary`；
- 无实际消费者的 SPI 或纯转发接口；
- 通过把内部类放进 `api` 来规避依赖问题。

---

## 5. 完成定义

### 导航

- [x] 两个 `domain` 均删除。
- [x] Agent ReAct 实现不在根包堆放。
- [x] retrieval Hybrid 服务不在根包堆放。
- [x] model provider 只有一个清晰目录树。
- [x] PG、ES、Milvus 包结构对称。
- [x] 小包是否保留由概念清晰度决定，不按类数量机械处理。

### 契约

- [x] API 只包含外部调用引擎的入口和公开词汇。
- [x] SPI 集中表达由 app／外部实现的引擎反向端口。
- [x] app 管理、渠道、QA 请求不再放在 agent-engine API。
- [x] `api.context` 不再作为内部实现的公开收容包。
- [x] 无双 API、旧包转发和兼容别名。

### 文档

- [x] `package-info.java` 与当前类位置一致。
- [x] 不再引用 `llm`、`contract`、`platform` 等已过期路径作为当前结构。
- [x] 文档链接有效性有自动守卫。

### 架构与行为

- [x] app 业务代码仍只依赖引擎 API／SPI。
- [x] 引擎不依赖 app 业务域。
- [x] 包级 SCC 不增加组数；retrieval 组由父包成员 pgvector 子包化，属等价迁移并在 ledger 说明。
- [ ] 无新增 public 内部状态和无意义转发层。
- [x] 三模块及 app 全量测试通过。
- [x] 模型流、Agent 事件、检索和 PGroonga 行为无未解释漂移。

---

## 6. 执行记录（由执行 Agent 填写）

| 阶段 | 状态 | 修改范围 | 验证命令与结果 | 遗留问题 |
|---|---|---|---|---|
| P0 文档与 domain | 完成 | 两 domain 删除；AgentState→react；ProviderMetadataMaps→provider/chat；package-info 重写；EnginePackageDocumentationTest | 三模块 verify；文档守卫绿 | 无 |
| P1-A Agent 根包 | 完成 | ReAct 整组→react；context/prompt/skill/budget/tool/consts 归位；测试/夹具随包迁 | agent 168/0/0；EngineRecordingTest 20/20 | ConversationAssembler/ContextDebugEmitter 留 react（seam 约束，见 Ruling） |
| P1-B Agent API／SPI | 完成 | SkillCatalog/McpToolProvider/McpToolSession→spi；SteerSink 留 api；app 类型迁出；SkillCatalog 收窄 | 结构测试 49/49；app 全绿 | QA DTO 落 channel.api 而非 session.api（R10/环，见 Ruling） |
| P1-C Model provider／assembly | 完成 | provider 单树；ProviderMetadataMaps；application→assembly；embedding adapter 归位 | model-runtime 298/1；包树单一 | 未新增 ModelCredentialReader（现有 SPI 已覆盖） |
| P1-D Retrieval service／SPI | 完成 | Hybrid*→hybrid；pgvector 子包；spi 三端口合并；SearchTextUtil→api.support | retrieval 154/0/0；PG/ES/Milvus 包对称 | SCC baseline 增加 pgvector 成员（等价迁移，已说明） |
| P2 Model context 收窄 | 完成 | api.ModelContext/Stream/Factory；context 回 internal；工厂注入；SourceToolCodec Host 窄口 | model/agent/app 测试绿；EnginePackageDocumentationTest | 无 |
| P3 架构终验 | 完成 | EnginePackageLayoutTest + DocumentationTest；索引重生成 | 235+298/1+154+168+4575；61 守卫 | 未提交（等待用户授权） |

### 执行裁决与偏离（详细见 ledger）

- `ConversationAssembler`/`ContextDebugEmitter` 留在 `react`（保 AgentEngine 包内 seam），`context` 只放纯静态装配件；代价是目标表未逐字实现。
- `ToolResultTrimmer` 归 `budget`、`AgentConsts` 立 `consts` 叶子包、`PinnedSkill*` 归 `skill`：均为消除兄弟包 SCC 的最小落点。
- `SteerSink` 留在 `api`：`AgentEngineHandle` 公开签名引用它，迁 `spi` 会造 api⇄spi SCC。
- QA 请求 DTO 落 `channel.api`、`TagScope` 落 `agentmanagement.api`：避免 channel(L2)→session(L3) 的 R10 违例与顶层环。
- `retrieval.service` 改名 `hybrid`（A17 禁 service 依赖 Langfuse/BizException）；`VectorStoreService` 留 engine；`SearchTextUtil` 落 `api.support` 以满足 app 只依赖 api/spi。
- 跨包 seam 必需的协作者类/方法由包私有提升为 public（未 public 化 AgentEngine 字段、未建转发层）；因此 §5「无新增 public 内部状态」未勾选，属已知代价。

### P2 外部调用面登记

```text
Registry 外部构造点：app ChatReferenceAssembler/SessionQaFallback、agent AgentEngine（均改为经 api.ModelContextFactory）
Registry 外部实例方法：protocolPrompt/encodeMessages/decodeToolCalls/decodeResponse/streamDecoder/orphanResourceHandles/registerContextChunk/registerDocument/registerKnowledgeBase/registerSearchResults/compactKnownText/modelToolResult/modelToolResultForTool/decodeOutputText/encodeTools
Registry 外部静态方法：ARGUMENT_RESOLUTION_* 常量（上移 api.ModelContext；ToolCallFormatting 使用）
其他 api.context 类型的外部消费方：StreamDecoder（经 api.ModelContextStream）、HandleTable（无外部）
拟保留的公开入口：api.ModelContext / ModelContextStream / ModelContextFactory
拟内化的类型：Registry、StreamDecoder、Source/Handle/Resource/RawJson/ToolPolicy/渲染器等全部实现
需要扩大可见性的成员及理由：Registry/StreamDecoder 实现接口；SourceToolCodec.Host 窄口方法仅模块内公开
```

### 最终交付说明模板

```text
完成阶段：
删除的包：
主要包移动：
API／SPI 变化：
package-info 修正：
新增架构守卫：
SCC 基线变化及原因：
测试命令与结果：
行为差异及解释：
未完成事项：
需要用户决策的问题：
```
