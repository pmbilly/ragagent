# D2 量化核查报告（W6-0 之一）——JdbcTemplate 直写点与检索面

- **日期**：2026-11-23　**方法**：静态代码核查（不起栈），逐文件读 SQL 形态与调用方
- **结论**：**无真实越权漏洞**。拍板从「A 收紧 fail-open」修正为「**C+：guard/fail-open 维持现状 + 系统通道显式化登记，RLS 全量批挂起**」。

---

## 1. 逐面证据

| 面 | 文件 | SQL 形态 | 判定 |
|---|---|---|---|
| **检索（PgVector 直写）** | `retrieval-engine/PgVectorRetrieveRepository`、`PgVectorEngineRepository`、`VectorStoreService` | 全部 `knowledge_base_id = ?`，无 tenant 谓词；embeddings 表**无 tenant_id 列** | **无越权**：`ChunkAccessGuard.requireKbAccess` 强制 `kb.tenant_id == 当前租户`（跨租户 403 `Permission denied to access this knowledge base`），kbId 已验证属当前租户后才按 kbId 查 embeddings。kb 级隔离是设计如此，RLS 对 embeddings 无列可加策略 |
| **启动恢复** | `config/StartupTaskRecovery`、`knowledge/recovery/KnowledgeStartupRecovery` | `UPDATE sync_logs/knowledges ... WHERE status='running'`（全表，无 tenant 谓词） | **有意的系统通道**：`@EventListener(ApplicationReadyEvent)` 系统启动事件触发（非用户请求）——启动时把所有租户的卡住任务复位，合理。KnowledgeStartupRecovery 被 StartupTaskRecovery 注入调用，同属启动流程 |
| **超时清理** | `knowledge/service/HousekeepingService` | `UPDATE knowledges ... WHERE summary_status=? AND updated_at<?`（全表） | 同上：`ApplicationReadyEvent` 系统调度，全局清理合理 |
| **知识 span 读写** | `knowledge/repository/KnowledgeSpanRepository` | 按 `knowledge_id/attempt/span_id` 过滤（knowledge_id 全局唯一） | **安全**：knowledge_id 来自任务载荷（后台管线内部值，非用户直接输入），按唯一 id 过滤天然不跨租户 |
| **方言工具** | `framework/persistence/DatabaseDialects` | 无业务 SQL | 排除 |
| **带谓词的正面例** | `TenantStorageQuotaAdapter`、`VectorStoreConfigService`、`AgentWebPages`、`AgentToolKbBackends`、`AgentToolBackends` | SQL 带 tenant 谓词 | 合规（这些 JdbcTemplate 直写点已手写补齐租户过滤） |

## 2. 数据对拍板的修正

**原方案预期**（"最可能落在 A 或 B1"）**被数据推翻**：
- 检索面有严密的上游租户校验（`ChunkAccessGuard`），PgVector 直写缺谓词不是漏洞；
- 全局维护 SQL 是 `@EventListener(ApplicationReadyEvent)` 系统调度，**不是用户越权面**；
- 因此 B1（"先补直写点谓词止血"）**无处可补**——没有需要止血的点。

**为什么不能选 A（收紧 fail-open）**：
- fail-open 放行的是「jsqlparser 解析失败的 SQL」。若收紧为「解析失败拦截」，**会把解析失败的正常业务 SQL 拦死**（复杂形态如 WITH/UNION/jsonb 函数在 46 表查询里客观存在）。D2 未证明这些 SQL 全部能被 jsqlparser 解析，盲收有误伤风险；
- D2 已证明无越权，fail-open 的"放行"在当前数据下没有造成实际越权——保持现状（防御性放行，拦不住时不误伤正常业务）比收紧更安全。

**最终拍板：C+**——guard 与 fail-open 维持现状，RLS 全量批（B2，46 表策略+双账号+真 PG 测试轨）**挂起**。

## 3. 但发现一项真实的架构欠账：系统通道没有显式表达

启动恢复/超时清理的全局 SQL 目前靠 **JdbcTemplate 直写绕开 guard** 隐式豁免——`@IgnoreTenant` 注解在主码 **0 处**。这意味着：
- guard 的「46 表必须带 tenant 谓词」语义与「全局系统维护 SQL」之间的矛盾，**没有被显式声明**——读者会误判为"这些 SQL 漏了租户过滤"；
- 若未来做 RLS（fail-closed 策略），这些全局 SQL 会被策略**拒绝**（无 tenant 谓词且没有 `'system'` 哨兵）——届时才发现就晚了。

**处置（0.5 天，零行为变化）**：
1. 给 4 个类的相关方法补类级/方法级中文注释：明确「本方法是有意的**系统维护通道**（启动恢复/超时清理），跨租户操作全局数据属设计语义，非租户过滤遗漏」；
2. 在 `TenantFilterGuard` 的类 Javadoc 补一段「系统通道」说明：系统维护路径（列 4 个类名）经 JdbcTemplate 直写绕开本守卫属有意设计，若将来引入 RLS 必须走 `'system'` 哨兵；
3. HANDOFF §11.1 登记一条「系统通道未显式化」的已知欠账及本次处置。

这一步不是安全修复，是**把隐式豁免变成显式契约**——为将来可能的 RLS 铺路（蓝图 Task 5 的 `'system'` 哨兵语义在今日代码里已有对应面）。

## 4. 遗留观察项（列入第二阶段，不在本批做）

- **RLS 全量批（B2）**：46 表策略 + 双账号 + 真 PG 测试轨（Testcontainers `ragagent/postgres:17-pgvector-pgroonga`）。触发条件：SaaS 强度隔离需求拍板、或出现 guard 系统性失效证据（D1 运行期拦截面证实越权漏网）。
- **D1（enforce 运行期拦截面统计）与 D3（复杂 SQL 占比）**：本批未做——按评审 Q2 的规则，D2 已给出明确结论（无越权），无需起栈佐证。若将来出现 guard 误拦正常业务的报告，再补 D1 定位。
- **embeddings 无 tenant_id 列**：kb 级隔离的既有设计，RLS 对它无效——检索面的安全永远依赖 `ChunkAccessGuard` 的上游校验，不依赖 RLS。
