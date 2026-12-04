# Map&lt;String,Object&gt; 分诊台账（P0-4）

> 编制日期：2026-12-04
> 范围：五模块主码（`backend/*/src/main/java`）的 `Map<String, Object>` 使用面，实测 **1,145 处**
> 工具：`scripts/tools/map-triage-report.py`（一次性分诊，保留供复算）
> 棘轮：`scripts/checks/check-map-budget.py` + `scripts/baselines/map-usage.baseline.json`
> 本批**不修任何一处**；修在哪、何时修由本表分类决定。

## 1. 口径与方法

- 计数按文本出现次数（含方法签名/字段/javadoc 中的类型提及），不是运行时分配数；预算棘轮因此衡量的是“源码类型面”，不是内存开销。
- 分类为启发式预打标，优先序 `C > D > A > B > E`；边界簇允许跨类，改造前须按簇复核。
- 人工复核修正一处：`PgVectorEngineRepository` 的 5 处参数是**写侧 `params` 接收**，不是“SQL 返回 Map”；C 类实际为 0（见 §4）。

## 2. 模块 × 类别矩阵

| 模块 | A 外部协议载荷 | B 动态配置 | C SQL 返回 Map | D Jackson 边界 | E 内部拼装 | 合计 |
|---|---:|---:|---:|---:|---:|---:|
| framework | 39 | 0 | 0 | 5 | 7 | 51 |
| model-runtime | 45 | 1 | 0 | 5 | 12 | 63 |
| retrieval-engine | 16 | 47 | 0 | 59 | 70 | 192 |
| agent-engine | 9 | 10 | 0 | 22 | 46 | 87 |
| app | 137 | 158 | 0 | 208 | 249 | 752 |
| **合计** | **246** | **216** | **0** | **299** | **384** | **1,145** |

## 3. 高密度文件（Top 20）

| 处数 | 类别 | 文件 |
|---:|---|---|
| 41 | D | `backend/retrieval-engine/.../opensearch/OpenSearchWriter.java` |
| 35 | E | `backend/app/.../session/rag/plugin/PluginRerank.java` |
| 28 | E | `backend/retrieval-engine/.../opensearch/OpenSearchSearcher.java` |
| 22 | B | `backend/retrieval-engine/.../opensearch/OpenSearchIndexAdmin.java` |
| 20 | D | `backend/app/.../channel/runtime/ToolDisplay.java` |
| 20 | D | `backend/app/.../session/conversation/AgentStreamBridge.java` |
| 20 | E | `backend/app/.../session/rag/plugin/PluginMerge.java` |
| 17 | D | `backend/app/.../session/rag/plugin/PluginQueryUnderstand.java` |
| 17 | A | `backend/app/.../session/support/ToolResultPersist.java` |
| 16 | E | `backend/app/.../memory/runtime/MemoryTrace.java` |
| 16 | B | `backend/app/.../session/rag/plugin/PluginSearchExecutor.java` |
| 15 | B | `backend/app/.../agenttools/knowledge/QueryKnowledgeGraphTool.java` |
| 15 | B | `backend/app/.../websearch/dto/WebSearchProviderTypes.java` |
| 14 | D | `backend/app/.../initialization/service/InitializationConfigService.java` |
| 13 | D | `backend/agent-engine/.../tool/ToolCallFormatting.java` |
| 12 | D | `backend/app/.../agentmanagement/dto/AgentResponses.java` |
| 12 | E | `backend/app/.../session/rag/plugin/ParentChunkMerger.java` |
| 11 | A | `backend/app/.../session/qa/suggestion/MessageSuggestionService.java` |
| 11 | A | `backend/app/.../session/rag/plugin/PluginChatCompletionStream.java` |
| 10 | B | `backend/app/.../knowledge/api/prompt/ExtractPrompts.java` |

完整逐文件明细见 `build/assessment/p0-p1-2026-12-04/map-triage.tsv`（构建证据，不入库）。

## 4. C 类：SQL 返回 Map（单独成表）

| 检查 | 命令 | 结果 |
|---|---|---|
| 主码是否还有 JDBC 查询返回 Map | `rg 'queryForMap\|queryForList' backend/*/src/main/java --type java` | **0 命中** |
| 疑似点复核 | `PgVectorEngineRepository` 的 5 处 `Map<String,Object>` | 均为写入参数 `params`（save/batchSave/estimateStorageSize/embeddingMap/chunkEnabledMap），不是 SQL 结果行 |

结论：C 类 **0 处**。蓝图 5.11.6 的“SQL 返回 Map”风险已由数据访问治理批（注解 SQL 清零、JdbcTemplate 收口）消除；本表保留为后续回归检查点。

## 5. 处置

| 类别 | 处置 | 说明 |
|---|---|---|
| A 外部协议载荷（246） | **豁免登记** | SSE/事件/连接器/provider 的线上 JSON 形状；由各协议测试与金片钉住，强类型化须与外部契约同步演进 |
| B 动态配置（216） | **豁免登记** | 租户/引擎/插件 config jsonb；键名是配置契约的一部分，除非做配置 schema 化，否则不引入强类型 |
| C SQL 返回 Map（0） | 无 | 见 §4 |
| D Jackson 边界（299） | **边界登记** | 反序列化入口的弱类型面；后续可逐文件换 DTO/record，但须先确认外部 JSON 形状 |
| E 内部拼装（384） | **改造候选（P3+）** | 纯内部数据装配；优先从 Top 20 的 E 类（PluginRerank/PluginMerge/MemoryTrace/ParentChunkMerger 等）专项切片，不进 P0/P1 |

## 6. 棘轮

- 守卫：`check-map-budget.py`；基线：`map-usage.baseline.json`；模块上限 = 本表实测值。
- `--write` 只在无超额时下调上限；新增一处必须从同模块预算内消化，不得放宽总体上限。
- 红态探针（已执行）：在 app 主码临时加一处 `Map<String,Object>` 提及 → `app 753 > 752` 红；移除后复绿。
- 本批不修代码，只把“不可见债务”变成“已分类 + 只减不增”的受控面。