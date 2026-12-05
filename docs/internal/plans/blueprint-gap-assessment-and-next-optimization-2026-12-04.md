# 蓝图对照评估与下一步优化计划（2026-12-04）

> **2026-12-05 勘注（执行后）**：本文为 2026-12-04 时点快照，部分"缺口/欠账"已由 P0/P1 批解决，正文不再逐处改写。已解决项以 `blueprint-p0-p1-execution-plan-2026-12-04.md` §14 台账为准，要点：`otlp-proto/` 已删除（换官方 `opentelemetry-proto` jar）、net.devh starter 已移除（显式 grpc 1.66.0）、i18n B15 已收尾、`orGoZero` 已改名（实际新名 `orZeroTime`）、Sa-Token/JobRunr/MCP 三欠账已按 D22~D25 落地。其中"otlp-proto 残留 4 文件待删"的原始定性有误——它是活依赖（见执行计划 §0.3 F-1），处理方式是替换而非裸删。

> **评估对象**：`docs/blueprint/architecture-blueprint.md`（2026-11-09 快照；蓝图正文已内嵌少量执行标注）
> **代码基线**：分支 `v0.12.3`，HEAD `b513bdf96`，领先 `origin/main` **77 个提交未推送**。工作区另含未提交的 `GlobalExceptionHandler` 客户端断流修复（+12 行 `AsyncRequestNotUsableException` 处理器与新测试 `GlobalExceptionHandlerClientAbortTest`，独立小修，未纳入本次对照）。
> **证据口径**：本文全部数字为 2026-12-04 现场 `rg` / 守卫脚本 / 迁移与基准产物取证；本次**未**重跑全量 verify。最近一次全量验证为同日 Modulith 批 BM-7 终验：app 4730/0/0/1、framework 241、model-runtime 299/1、retrieval-engine 158、agent-engine 168、62 守卫、前端 861 + type-check + check:api + build、真 PG IT 41/0/0/0、冒烟与镜像检查全部通过。
> **结论速览**：第一阶段结构性目标基本达成；收官卡在"验收判据与安全网"而非代码本体——Playwright 界面 e2e 与可复跑检索回归门禁两项测试资产缺失、验收 #6（Python 守卫清零）已被现实改写需正式修订。技术栈四欠账（Sa-Token、JobRunr、MCP SDK 批、Redisson/事件登记表）待排。第二阶段 C 端身份已提前开工约三成。

---

## 1. 总评

| 层面 | 结论 |
|---|---|
| 结构与边界 | ✅ 达成。五模块骨架 + contract 解散 + 17 域 Modulith 1.4.14 零违例（2026-12-04 当日收官）+ ArchUnit 1.4.2 44 项 + Boot 3.5.16 |
| 数据与租户 | ✅ 达成。V1/V2 基线、69 条 RLS 策略、手写租户谓词清零（残留 9 行均为登记过的系统/builtin 通道）、真 PG IT 41 |
| API 与前端 | ✅ 主体达成。rawBody/Go 工具近清零、三组 URL 台账 396 条全 done、前端类型 100% OpenAPI 生成（schema.d.ts 24,050 行 + check:api 守卫） |
| 多语言 | ✅ 主体达成。错误文案默认 en-US 手写源 + 7 语种 × 920 键、字面量首参 0/88；残留 expression 形态 28 处与 B15 收尾 |
| 检索 | ✅ 达成且超蓝图预期。PGroonga 已替换 ParadeDB，70 例 × 6 语种基准对拍：pgroonga-bigram keyword recall@10 = 0.906（paradedb-current 0.578 / paradedb-icu 0.672），泰语从 0.0 修复到 0.67+ |
| 安全网 | ❌ 未达成。无任何 Playwright/e2e 资产；检索基准是换库对拍产物，未固化为可复跑门禁 |
| 技术栈欠账 | 🟡 四项未做：Sa-Token、JobRunr、MCP 官方 SDK + 取消通知 + fail-open 清理、Redisson/两级缓存/事件登记表 |
| 外围收尾 | 🟡 docreader 仍在根目录（未入 services/）、otlp-proto 残留 4 文件、net.devh starter 未换、mcp-server 已切新 API（12 测试） |
| 验收条款 | 🟡 #6（check-*.py 清零）与 #8（旧系统录制 e2e）两条验收按原文已不可达，需拍板修订判据 |

---

## 2. 蓝图 §7 验收标准逐条对照

| # | 蓝图验收条款 | 状态 | 2026-12-04 现场证据 |
|---|---|---|---|
| 1 | 无 contract 模块；主码无 Ops/Support/Helper/Facade 后缀类 | 🟡 部分 | contract 已解散；停用引擎面（D17 保护）残留 14 个 `*Ops`（doris/opensearch/qdrant/sqlite/tencentvectordb/weaviate）；另有 8 个 `*Support` 主码类：`AgentRunSupport`、`AgentRequestSupport`、`ParserEngineOverridesSupport`、`EmbedChannelSupport`、`SyncCursorSupport`、`McpControllerSupport`、`ModelDebugFormSupport`、`QaScopeSupport` |
| 2 | 无 `@RequestBody String`、无 Go 兼容工具 | 🟡 1 处尾巴 | rawBody = 0；`trimGo`/`GoJsonBindError` = 0；残留 `FeishuConfigCodec.orGoZero` 10 处调用（飞书连接器零值语义） |
| 3 | app 主码无手写租户条件；全租户表 RLS；有跨租户拒绝测试 | ✅ 达成 | XML 中 `tenant_id = #{}` 谓词仅 9 行、全部为登记的系统/builtin 通道（TenantAPIKey 认证前查询、McpService/CustomAgent 的 `OR is_builtin` 共享行）；`migrations/schema/90_rls.sql` 生成 69 条 CREATE POLICY；`check-tenant-rls-policies`/`check-tenant-scope` 守卫绿；真 PG IT 41 含跨租户拒绝矩阵（报告门槛 20+9） |
| 4 | 业务异常带错误码 + i18n key；messages 覆盖前端同语种 | 🟡 接近达成 | 默认 bundle = en-US 手写源（`code_十位码` 920 键）× 7 语种文件（zh-CN/zh-HK/es-ES/pt-BR/ru-RU/th-TH + 默认）；app 主码 `BizException` 88 处、字面量首参 = 0；inventory 工具入册 1196 个创建点、残留 expression 形态 28 处；B15（旧设施删除、翻译校对、终验）未执行 |
| 5 | 前端 API 类型 100% 由 OpenAPI 生成 | ✅ 达成 | `frontend/packages/api-client/src/schema.d.ts` 24,050 行，`npm run check:api` 与入库 OpenAPI 快照逐字对拍；174 生成别名 + 46 动态登记守卫 |
| 6 | 架构规则全部 Java 测试表达；`scripts/check-*.py` 清零 | ❌ 未达成（方向已改写） | 现存 54 个 `check-*.py` + 37 个基线/登记 JSON，`run-guards.sh` 共 62 条全绿。模块结构已由 Modulith `verify()`（无过滤）+ ArchUnit 表达；BM-6 对照矩阵结论"全部保留"。守卫现存职责大半为契约/文档/文本卫生/基线棘轮，与蓝图"清零"条款冲突，需修订判据 |
| 7 | 检索回归集召回不低于迁移前基线 | 🟡 部分 | `deploy/search-benchmark`：70 例 × 6 语种（zh/es/fr/pt/ru/th + multi）× 3 重复，ParadeDB×4 配置 vs PGroonga bigram 对拍已完成并支撑换库决策；但它是**一次性对拍产物**，未固化为可复跑门禁 |
| 8 | 旧系统上录制的界面端到端测试全部通过 | ❌ 未达成（前提失效） | 全仓无 Playwright/e2e 资产；"旧系统"在逐月重写中已被吞没，原文判据失去录制对象，需改为"当前系统录制 + 二阶段改版对拍" |

## 3. 蓝图 §4.3 第一阶段范围对照

| 条目 | 状态 | 证据 |
|---|---|---|
| 1. §5 全部架构改造（模块/framework/域分层/API/RLS/表结构/技术栈） | ✅ 主体 | 见 §4；唯一例外为 6 种停用引擎界面下拉减少（D17 已裁） |
| 2. 后端错误提示按请求语言渲染 | 🟡 主体 | 见验收 #4；界面位置与交互未动 |
| 3. PGroonga 替换 ParadeDB（通用配置、不依赖 KB 语言） | ✅ 达成 | 镜像 `ragagent/postgres:17-pgvector-pgroonga`（dev/langfuse/prod 三处 compose + Testcontainers 同款）；`migrations/schema/00_extensions.sql` 声明 pgroonga；`EngineDescriptorCatalog` postgres = pgvector + PGroonga；基准对拍数据见 §7-2。已观察代价：索引体积 ~121MB vs ParadeDB ~3MB（1026 行基准库）、p95 0.24ms 但 max 7.8ms |
| 4. IM 与嵌入渠道合并为 channel 域 | ✅ 达成 | `channel` 域存在，`EmbedChannel*`/`ImChannel*` 控制器 + `runtime/ImTypes` 同域 |

**第一阶段按蓝图原文的剩余工作**：验收 #6/#8 判据修订、检索回归门禁固化、Go/Support 残尾清零、i18n B15 收尾、外围收尾（见 §7-D）。

---

## 4. §5 目标结构与技术栈对照

### 4.1 结构（蓝图 5.1/5.2/5.5）

| 项 | 状态 | 证据/偏差 |
|---|---|---|
| 五模块依赖单向 | ✅ | framework / model-runtime / retrieval-engine / agent-engine / app；ArchUnit + Modulith 双层守卫 |
| 域内固定包（api/controller/service/repository/mapper/entity/vo/assembler/bo） | 🟡 | 17 域目录重排完成；`assembler` 目录 12 个但全为手写（pom 无 MapStruct）；`bo` 目录 0 个（蓝图本就"按需"，当前以 api 端口 DTO 承担，合规） |
| 域模型 vs 蓝图 5.4 清单 | 🟡 已登记偏离 | 实际 17 域：knowledge.wiki 内嵌（D-01）、tenant/system 并入 auth（D-02）、initialization 独立；Modulith 批已逐项登记，蓝图 5.4 清单应据此修订 |
| 引擎 api/spi 暴露、内部包不可见 | ✅ | E0~E6 收敛 + ArchUnit 引擎边界测试 |
| contract 解散归属 | ✅ | error/pagination/json 归 framework；模型/检索/agent 归三引擎 api；业务包归各域 api |

### 4.2 技术栈（蓝图 5.9 / 4.2 决策表）

| 选型 | 状态 | 备注 |
|---|---|---|
| JDK 21 / Boot 3.5.16 / Jackson 2.21.4 | ✅ | 当日 BM-1 完成（Spring 6.2.19） |
| Spring Modulith 1.4.14 + ArchUnit | ✅ | 当日 BM-2~BM-7：17 域显式 allowedDependencies、无 OPEN、无 `:: *`、无违例基线；ArchUnit 升 1.4.2 |
| MyBatis-Plus + Flyway | ✅ | 注解 SQL 0、直注 Mapper 0、JdbcTemplate 13 文件（retrieval pgvector 3 个合规；app 内 8 个为已裁决保留面：span/grep/房屋清理/配额适配等，与蓝图"仅 retrieval"存在口径差，属 D2 裁决范畴） |
| V1 基线生成 + 分域脚本合并 | ✅ | `migrations/schema/*.sql` 分域 + `assemble-v1-baseline.py` 装配 `migrations/versioned/V1__baseline.sql` + `V2__resource_bindings_owner_id_bigint.sql` |
| 自建 PG 镜像（17 + pgvector + PGroonga） | ✅ | `deploy/db/Dockerfile` + 三处 compose + Testcontainers 同款 |
| 检索三引擎上线、6 种停用保留 | ✅ | `EngineDescriptorCatalog` 仅 postgres/elasticsearch/milvus；停用引擎包保留不注册 |
| Testcontainers 真 PG IT | ✅ | failsafe 41/0/0/0，报告硬门槛 20+9 |
| MapStruct | ❌ | 未引入；assembler 全手写（低优先拍板：维持或引入） |
| Redisson（分布式锁注解、两级缓存、失效广播总线） | ❌ | 现为自研 `RedisDistributedLock`/`RedisLockHandle` + wiki 锁 + `MemoryLockedOperations`；两级缓存/总线未建（拍板：偏离登记或引入） |
| JobRunr 替换 7 套自研队列 | ❌ | 仍存 15 个队列类（6 个 Redis 任务队列 + InProcess 变体 + `WikiPendingQueue` + `QaQueue` + 2 个 Wiring） |
| Sa-Token 三账号体系 | ❌ | 现为手写过滤器 + `config/route` 统一路由策略（W1 收口）+ `check-route-policy` 守卫；Modulith 批收官声明"下一步进入独立 Sa-Token 方案" |
| OpenTelemetry 官方 SDK | ❌ | Langfuse ✓（compose 全套 + model-runtime 装饰器沿用）、Micrometer ✓；`otlp-proto/` 残留 4 文件待删 |
| gRPC 去 starter | ❌ | 根 pom 仍用 `net.devh:grpc-client-spring-boot-starter` |
| 前端 pnpm workspace | 🟡 偏离 | 实际 npm workspaces（package-lock.json）；apps/console + widget ✓；packages 实际 5 个（api-client/request/shared-utils/shared-ui/chat-kit），比蓝图 {api-client, i18n, ui} 更细 |
| openapi-typescript + openapi-fetch | ✅ | 前端类型生成链路 + 守卫 |
| SseEmitter 流面 | ✅ | 三入口 + 流泵 + 契约金片；全局 HTML 转义已删（access/html 包消失） |
| Nimbus OAuth（D27）/ jjwt | 🟡 | 会话 JWS 用 jjwt；OIDC 与 MCP OAuth 仍自研（mcp 域 184 个 Java 文件） |

### 4.3 数据访问与跨域（蓝图 5.11）

- 写路径治理 ✅：注解 SQL 0、`updateById` 默认、事务上移 Service（`MemoryTxTemplate` 已删）。
- 跨域读取走属主域 api ✅ 主体：`ModelReferenceProvider`/`VectorStoreReferenceProvider`/`StorageReferenceProvider` 三套 Provider 端口 + knowledge 侧 Adapter 均在；auth⇄storage 跨域端口已解环；grep 检索已落 knowledge api（`GrepChunkMapper` XML foreach）。`ImCommandSet`/`DatabaseQueryTool` 对 `knowledge_bases` 的引用为提示词与登记文本，非 SQL 依赖。
- 残尾：app 内 `JdbcTemplate` 8 处保留面（span 写入、房屋清理、启动恢复、配额适配、grep 背端等）与蓝图规则 3 的"仅 retrieval-engine"口径有差，属 D2 裁决范畴，建议在守卫登记表中显式白名单化。

### 4.4 MCP（蓝图 5.12）

| 目标 | 状态 |
|---|---|
| 审批持久化（mcp_tool_approvals 表 + 挂起不占线程） | ✅ 表与 Mapper 已在；Redis Pub/Sub 跨实例回复已清（0 引用） |
| 删除 fail-open 开关 | ❌ 主码仍有 19 处 failOpen 引用 |
| 用户停止时发 notifications/cancelled | ❌ 0 引用 |
| 官方 Java SDK 同步客户端（D26，半天 spike 前置） | ❌ 未启动；协议客户端仍自研 |
| Nimbus 收编 OAuth（D27） | ❌ 未启动 |
| 工具包装迁 agenttools | 🟡 agent-engine 已有 McpToolProvider/McpToolSession 端口；域内职责拆分未完成 |

---

## 5. 第二阶段：已提前量与未动项

**已提前开工（约三成）**：

| 蓝图二阶段条目 | 状态 |
|---|---|
| customer 域 + passports/customers 全局表（D21 独立体系） | ✅ 表已入 V1（`10_foundation.sql`）、customer 域 + 控制台管理页在；平台级风控、两级注销未核对 |
| widget 宿主代客登录 / 登录模式强制 / 标准 JWS / frame-ancestors / 只递票 | ✅ L1~L9 已收官（2026-11-25） |
| mcp-server 切新 API | ✅ 12 个测试随 REST 批完成 |

**未动**：moderation / lead / handoff 三域；channel 新增公众号、小程序客服、微信客服；管理员开场问题与欢迎语多语言 + 一键翻译；KB 主语言 → ES/Milvus 分析器与查询端按语言分词；按访客限流、Token 预算、FAQ 命中免调大模型；单租户部署开关；挂件手机端优先改版；语言取值顺序加"客户偏好"一级。

---

## 6. 已登记偏离与待确认偏离

**已拍板/已注记（不算缺口）**：不启用 `@TableLogic`（S4/D2，蓝图 5.11.4 已注）；H2 按域渐进保留（D1，已注）；owner_id 转 bigint（V2）；默认回落 en-US（蓝图 5.6.3 已注）；客户配额移除（2026-12-02 拍板）；refresh token 不加（挂起维持）；D21 独立体系拍板并落表；17 域模型与蓝图 5.4 的三处差异（D-01~D-03 登记）。

**待确认/待登记**：npm 代 pnpm；MapStruct 不引入；Redisson 不引入（自研锁）；jjwt 代 Nimbus；app 内 JdbcTemplate 保留面。这五项建议在下一版蓝图中作为 ADR 追记，而不是留成"账面缺口"。

**卫生尾巴（P3 素材）**：`Map<String,Object>` 主码 1145 处未分类 triage（app 752 / retrieval 192 / agent-engine 87 / model-runtime 63 / framework 51，较蓝图时点 1256 仅降 ~9%——它从未被立过专项）；`ResponseEntity` 655 处（REST 重设计后为带类型 VO 返回，无 `ResponseEntity<?>` 裸态，非 Go 残留）；Modulith 批遗留 D-05（包级 SCC 4 组基线）、D-06（javadoc 分叉删 generated-migrations）、D-08（mapper XML DTD 外网依赖）、D-09（check-domain-contracts 基线 6 条 vs 实际 40 边）；v0.12.2 遗留 wrapperFiles 基线；chunks/by-id 404（agent 引用载荷）；审计展示名、avatar 只存不用、ES 482 真实点检、AgentEngine 557 行大类；前端 `/platform → /console` 路由改名（评估完未实施）。

---

## 7. 差距分级汇总

| 级 | 内容 | 判定 |
|---|---|---|
| A 收官缺口（第一阶段句号） | 检索回归门禁固化；Go/Support 残尾（orGoZero ×10、8 个 Support 类）；i18n B15 收尾；otlp-proto 残留 | 小体量、可一批完成 |
| B 判据修订（验收条款） | #6 Python 守卫去留；#8 界面 e2e 判据 | 需拍板，不拍板则验收表永远挂红 |
| C 技术栈欠账 | Sa-Token、JobRunr、MCP SDK 批（含 cancelled/fail-open/Nimbus）、Redisson/两级缓存/事件登记表、net.devh、MapStruct | 均有运行中的替代实现，属"蓝图选型 vs 现实"收敛 |
| D 外围与卫生 | docreader 入仓 services/（现仍在根目录，proto 一份）、mcp-server 文档刷新、Map triage、Modulith D-05~D-09、77 提交未推送 | 零散收尾 |

---

## 8. 下一步优化计划（P0 → P3）

### P0 收官固化批（建议立即，体量小）

| 项 | 内容 | 验收 |
|---|---|---|
| P0-1 检索回归门禁 | 把 `deploy/search-benchmark` 从一次性对拍升级为可复跑门禁：固定 corpus + 期望命中入库，pgroonga-bigram 聚合指标作阈值基线（keyword recall@10 ≥ 0.90、negative_false_hit_rate = 0、泰语等弱语种单列下限）；换索引配置、升引擎、改 RRF 时强制对拍 | 蓝图验收 #7 真正落地；CI 或 `-Pit` 可复跑 |
| P0-2 Go/Support 残尾清零 | `orGoZero` → `orEpoch`（10 处调用 + 定义）；8 个 `*Support` 类按职责收编或改名；删除 `otlp-proto/`（4 文件） | 验收 #1、#2 完全达成；62+ 守卫与全量绿 |
| P0-3 i18n B15 收尾 | 28 处 expression 形态归位；删除迁移期旧码设施；机器译文人工校对抽检；`error-i18n-inventory.py` 结果对账入册 | 验收 #4 完全达成 |
| P0-4 Map triage | 1145 处 `Map<String,Object>` 分类：外部载荷/动态配置 → 守卫豁免登记；SQL 返回 Map → 清零改造清单（5.11.6 口径） | 分类表 + 豁免基线落盘，不再挂"未处理"账 |

### P1 认证与异步批（技术栈欠账，按既定顺序）

| 项 | 内容 | 前置/风险 |
|---|---|---|
| P1-1 Sa-Token（D20） | Modulith 批已声明为下一步；`sa-token-migration-2026-11-22.md` 需按 auth/customer/channel/session 已稳定边界重估。**同时给出替代项**：W1 已把路由策略收口 `config/route` + 守卫，D20 原动机（规则散落）已部分消解，"维持手写 + 登记偏离"是合法选项 | 拍板后再开工 |
| P1-2 JobRunr（D19） | 7 套自研队列 → JobRunr + PG 存储；Redis 只留 SSE/锁/缓存；worker 执行前注入租户上下文（ForkJoin 不继承 TenantContext 的坑已知） | 当前队列运行正常，收益=重试/失败列表/同事务入队/面板；需逐队列行为对拍 |
| P1-3 MCP 批（D26/D27） | 官方 SDK 半天 spike（每跳 SSRF + 按用户注入 OAuth）→ 采纳或退回自研补缺口；实现 `notifications/cancelled`；删除 fail-open（19 处）；Nimbus 收编 OIDC + MCP OAuth | 界面交互不变 |
| P1-4 锁/缓存/事件选型 | Redisson vs 自研锁登记偏离；两级缓存与失效总线是否立项；蓝图 5.5.5 的 AFTER_COMMIT 事件发布登记表 → Modulith events（BM 批明确排除过，需解封）或自建 outbox 或维持直调 | 三个小拍板 |
| P1-5 gRPC 去 starter | net.devh → grpc-java 直用（docreader 单 channel） | 低风险小批 |

### P2 第二阶段产品批（需产品优先级输入）

建议顺序（依据"C 端已开工的延续性优先"）：

1. **C 端身份收尾**：passport 平台风控、两级注销、IM 绑定口径核对（现绑定 users.id 与 D21 体系的一致性）。
2. **channel 新增**：公众号、小程序客服、微信客服（转人工依赖 D13 渠道原生接待）。
3. **moderation / lead / handoff** 三域新建（handoff 首个对接对象待拍板，蓝图 §8.4）。
4. **运营多语言**：开场问题/欢迎语多语言结构 + 一键翻译；语言取值加"客户偏好"。
5. **检索多语言**：KB 主语言属性 → ES 分析器/Milvus BM25 分词/查询端按语言分词（第一阶段已由 PGroonga 通用 bigram+NFKC 兜底，此项只影响 ES/Milvus 客户）。
6. **配额限流**：按访客限流、Token 预算、FAQ 命中免调大模型（注意与已拍板的"不做客户配额"边界区分——后者是租户级客户配额，本项是访客运行时预算）。
7. **单租户部署开关**、**挂件手机端优先改版**。

### P3 卫生批

77 提交推送拍板；在途 client-abort 修复收尾提交；wrapperFiles 基线、chunks/by-id 404、审计展示名、avatar、ES 482 点检、AgentEngine 拆分、Modulith D-05~D-09、`/platform→/console`；README/docs 权威口径按本对照刷新（62 守卫、17 域 Modulith、Boot 3.5.16）。

---

## 9. 拍板项清单

| # | 决策 | 选项与倾向 |
|---|---|---|
| 1 | 77 个提交是否推送 | 用户纪律：推送须明确确认；建议尽快推，长分支漂移风险在增长 |
| 2 | 验收 #6 守卫条款 | A 渐进 Java 化（只迁架构语义类）/ B 分类保留 + 修订蓝图验收条款（**倾向**：结构已由 Modulith/ArchUnit 承担，脚本管契约卫生，双轨各司其职）/ C 全量迁移（成本高、收益低） |
| 3 | 验收 #8 界面 e2e | 录制当前系统主流程作二阶段回归网（有维护成本）/**缩编判据为 API 冒烟 + 检索门禁**（现有 ci-smoke 已覆盖后者） |
| 4 | Sa-Token 迁移 vs 维持手写 | Modulith 批既定下一步 vs 登记偏离；给挑战点：D20 动机已被 W1 收口消解一半 |
| 5 | JobRunr 时点 | 现在做（7 套队列越晚迁对拍成本越高）vs 维持自研登记偏离 |
| 6 | 锁/缓存/事件三选型 | 自研锁登记偏离 / Redisson；两级缓存立项与否；事件登记表走 Modulith events / outbox / 维持 |
| 7 | MCP 官方 SDK spike | 半天验证即可出结论（蓝图 D26 原文设计） |
| 8 | P2 产品优先级 | channel 新增渠道 vs moderation/lead/handoff 谁先行 |

---

## 10. 与既有计划文档的衔接

- `boot-3.5.16-spring-modulith-2026-12-04.md`：当日 BM-0~BM-7 已全部收官，本评估直接采信其台账数字。
- `error-message-i18n-implementation-2026-11-27.md`：B0~B9、B14 已执行入台账；B10~B13 实际进度超台账记载（920 键已落），P0-3 只做 B15 收尾。
- `sa-token-migration-2026-11-22.md`：P1-1 的底稿，需重估。
- `frontend-split-prework-2026-11-23.md` / `console-route-prefix-platform-to-console.md`：前端拆分与路由改名两项拍板悬置中，归 P3。
- `data-access-governance-2026-12-02.md`：Task0~14 已收官；wrapperFiles 基线为唯一登记遗留，归 P3。
- `docs/internal/HANDOFF.md`：守卫总数与接手面以其中登记为准（当前 62 条）。
