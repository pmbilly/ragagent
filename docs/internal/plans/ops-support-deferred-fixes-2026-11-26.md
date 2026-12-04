# Ops/Support 收口遗留三项修复任务书（M-5 / M-6 / I-2 盘点）

> 日期：2026-11-26
> 状态：待实施
> 执行者：独立实施 Agent
> 前置：ops-support-back-reference-remediation-2026-11-26.md 已全批收官（778c36558..627b1eaae，18 commits）。
> 终审（无 Critical）遗留 3 Important + 6 Minor，其中 1 Important + 1 Minor 在本批已处置或裁决维持，
> 本文只覆盖**尚未处置的三项**：M-6 字段名正名、M-5 logger 漂移披露、I-2 端口拆窄盘点。

## 0. 工作区与已知坑（先读）

- 分支 v0.11.4，起点 627b1eaae。树应干净（只有本任务书未跟踪）。
- 全量命令：`cd /Users/billy/ragagent && env -u SYSTEM_AES_KEY ZZ_PG_JDBC=jdbc:postgresql://localhost:15432/RagAgent JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -B verify`
- 静态面快验：`mvn -B process-test-classes`（~75s，守卫+spotless 前移在这里）。
- 已知坑（上一批实测）：
  - `rg -r` 是 --replace 旗标，会把匹配在**显示层**替换（排查时别带 -r）。
  - 守卫 `--write` 只**收紧**（与基线交集），不能用来新增基线条目。
  - 改名一律先 `git mv` 到新文件名再改内容；**不要**原地改写类内容后删旧文件。
  - `-pl backend/app` 不带 `-am` 会因兄弟模块未 install 假败。
  - 文件增删后文档索引守卫会红：跑 `scripts/generators/gen-module-map.py` / `gen-arch-index.py` /
    `gen-domain-index.py` / `gen-port-map.py` / `check-route-policy.py --map` 再生成即绿。

## 任务 A：字段名随类型正名（M-6，现在修，一次提交）

终审点名的三处（字段名含 Ops/旧语义，类型已在本批正名）：

| 文件 | 现字段名 | 字段类型 | 建议新名 |
|---|---|---|---|
| `backend/app/src/main/java/com/ragagent/channel/controller/EmbedInteractionController.java`（约 :56-58） | `mcpApprovalOps` | `McpApprovalPort` | `mcpApprovalPort` |
| 同上 | `embedSessionOps` | `EmbedSessionCatalogPort` | `embedSessionCatalog` |
| `backend/retrieval-engine/src/main/java/com/ragagent/retrieval/HybridSearchService.java` | `storeGroupOps` | `HybridStoreGroupRouter` | `storeGroupRouter` |

步骤：
1. 逐处改名（字段声明、构造器赋值、方法体内全部引用）。只改字段名，不改任何行为。
2. **同类扫描**：`rg -n 'private|final' --glob '*.java' backend | grep -iE '\w+Ops\b'`
   ——凡**字段/局部变量名**含 `Ops` 但其类型已是正名类的，一并正名。排除项（**不许动**）：
   - 六冻结引擎（doris/opensearch/qdrant/sqlite/tencentvectordb/weaviate）的一切，包括
     `ElasticsearchV7/V8RetrieveRepository`、`MilvusRetrieveRepository`、`DorisRetrieveRepository` 等
     repository 内的 `searchOps`/`writeOps`/`adminOps` 字段——它们指向的仍是保留回引的存量类，
     属于 ES/六引擎保留回引范围，另批处理；
   - `src/test`、`src/testFixtures` 内的一切；
   - 保留回引类（方案 §10 台账：WikiIngestRunner / FaqImportBatchService / SessionQaResolution /
     DataSourceSyncExecutor / ImStreamPipeline / ImQaRunner / AgentSuggestedQuestions 等）**内部**的字段。
3. 若扫描只发现上表三处，就只改三处——不为了凑数扩大范围。

验收：
- `mvn -B process-test-classes` 绿（编译+spotless+守卫）。
- 定向测试：
  `mvn -B -pl backend/app -am -Dtest='EmbedContractTest,EmbedChannelPersistenceTest,EmbedAccessPolicyTest,EmbedChatPayloadPatchTest' -Dsurefire.failIfNoSpecifiedTests=false clean test`
  与 `mvn -B -pl backend/retrieval-engine -am -Dtest='HybridSearchServiceStoreGroupTest,HybridFusionServiceStoreRankTest,HybridResultAssemblerContextExpansionTest,HybridResultAssemblerMediaMetadataTest' -Dsurefire.failIfNoSpecifiedTests=false clean test`
- 提交信息建议：`refactor: 字段名随类型正名（终审 M-6）`

## 任务 B：logger 名漂移补披露（M-5，现在修，与任务 A 同批或紧随）

上一批迁移搬动了日志语句的**所属类**，logger 名随之变化（消息文本与级别不变）。在
`docs/internal/HANDOFF.md` §12 的 **OSR 行**末尾（验证列）补一段：

```
logger 名漂移（观测面，消息/级别不变）：switch-tenant WARN（→UserSessionService）、
multi-store retrieve WARN ×2 与 resolve store engine（→HybridStoreGroupRouter）、
Milvus 集合日志 ×5（→MilvusCollections）、memory touch/promote WARN（→MemoryUsageWriter /
MemoryCatalogService）、LLM Usage（→RemoteApiClientContext，已在 B8 披露）。
```

验收：纯文档；不跑测试。与任务 A 同一提交或紧随提交均可。

## 任务 C：EmbedSessionCatalogPort 拆窄盘点（I-2，**只出提案不改代码**）

背景：`backend/app/src/main/java/com/ragagent/channel/api/EmbedSessionCatalogPort.java` 有 10 个方法
（上限 7），系 `EmbedSessionOps` 换名后落入 contract-shape 预算，已登记
`scripts/baselines/contract-shape.baseline.json`（理由在条目内）。终审指出该登记与守卫「不能新增条目」条款冲突；
真正解法是拆窄。**这是跨 channel/session 两域的端口契约设计，禁止顺手改代码。**

产出：一份提案文档（建议 `docs/internal/plans/embed-session-port-split-proposal.md`），内容：
1. 10 个方法逐个列：签名、实现所在（`EmbedSessionCatalogAdapter` / session 域）、
   channel 侧消费者（三个 Embed 控制器 + `EmbedChannelService`）、调用频度语义（写路径/读路径/门校验）。
2. 按「会话生命周期（create/delete/list/claim）」vs「会话门校验（ownership/attachOwner/countSessions）」
   的自然边界给出 2~3 个拆法（如拆两端口、部分回 session 域内部端口、保持现状+登记），各自列：
   改动面（文件数）、契约风险（金片/端点）、`check-contract-shape` 的达标情况。
3. 给出推荐项与理由，**不实施**，等用户拍板。

验收：提案文档落盘；不跑测试、不改任何 Java/脚本。

## 提交与顺序

1. 任务 A（+B 可同批）→ 静态面 + 定向测试 → 提交。
2. 任务 C 独立提交（纯文档）。
3. 全量 `mvn -B verify` 最后跑一次（预期五模块 145/333/326/158/4353，守卫 53 绿）。
4. 提交后**不推送**，等用户确认。
