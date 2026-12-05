# 蓝图 P0 收官 + P1 基础设施实施方案

> **文档状态**：收官（2026-12-05）——P0-1 用户跳过；P1-1 Sa-Token 按缓做关闭；其余计划任务完成（含偏差登记）
> **编制日期**：2026-12-04
> **执行对象**：接收本方案的独立实施 Agent（或后续会话）
> **工作目录**：`/Users/billy/ragagent`
> **上游依据**：`blueprint-gap-assessment-and-next-optimization-2026-12-04.md` §8；**用户拍板（2026-12-04）：暂不做界面 e2e（验收 #8 挂起），先做 P0 与 P1**
> **实施顺序**：PRE → P0-1 → P0-2 → P0-3 → P0-4 → P1-5 → P1-2 → P1-3 → P1-4 → P1-1
> **版本锁定**：JDK 21、Boot 3.5.16（已在线）；新增依赖初值 sa-token 1.46.0、JobRunr 9.0.1、`io.modelcontextprotocol.sdk:mcp-core` 2.2.0、Nimbus oauth2-oidc-sdk 11.x 线、`io.opentelemetry.proto:opentelemetry-proto` 1.x 线——**均须在引入时以 Maven Central 与依赖树实测复核后锁定，版本号只在此处定义**
> **提交纪律**：逐任务提交；**不主动推送**；红态探针不提交；金片/OpenAPI/迁移文件的任何变化先停、列出 diff、等用户批准

---

## 0. 执行说明

### 0.1 全程硬约束

1. 命令默认从仓库根执行，JDK 21（本机须先 `export JAVA_HOME` 指向 brew openjdk@21，keg-only）；管道/后台命令用 `PIPESTATUS` 验证退出码，防假绿。
2. 不修改 `docs/blueprint/architecture-blueprint.md` 来迁就代码；现实与蓝图不一致时登记偏差（见 §13 拍板项），蓝图条款的修订只能由用户批准。
3. 对外契约默认零变化：HTTP 状态、信封、SSE 事件序列、OpenAPI、错误码（P0-3 有明确豁免清单除外）。出现契约差异先停止、分类、审查，不得直接 `contract.refresh` 或刷新 OpenAPI 快照。
4. 定向 Maven 命令带 `-am`；`-pl backend/app` 时必须 `-Dtest` 明确且用 Surefire 报告核实测试确实被发现，不接受 0 通过。
5. 新增守卫必须：文件命名 `scripts/checks/check-*.py`、登记 `run-guards.sh`、更新 `scripts/README.md` 分类计数、配红态探针；基线文件只能由所属脚本 `--write` 更新且只收紧不放松。
6. 删类/搬包后：`package-info` 计数与四个 gen 脚本（`gen-arch-index` 等）同步重跑；新文件必须 EOF 换行；javadoc `@link` 断链自查。
7. 数据库红线：**V1 基线 checksum 不可改**；任何 schema 变化走 V3+ 增量（现有先例：V2、customer 配额 V14 删列）；本批预期新增迁移文件仅两处可能（JobRunr 建表备选、Sa-Token DROP auth_tokens），都必须先过 §13 拍板。
8. Modulith 约束（BM 批遗产）：`BusinessApplicationModulesVerifyTest` 无过滤 `verify()` 必须全程绿；不许 OPEN、`:: *`、违例 filter、刷新基线造零违例；域内重组不动公开面。
9. 租户红线：新表（JobRunr 自建）必须登记 tenant-table-classification 系统表 + TenantLine ignoreTable 清单；测试覆盖租户上下文按 `@SpringBootTest(properties="ragagent.persistence.tenant-line=auto")` 口径。
10. 不使用 `git reset --hard` / `git clean -fd` 回退；优先 `git revert`。不覆盖他人未提交改动。

### 0.2 红灯处理原则

1. 先判断：PRE 基线既有问题、本任务新增问题、环境缺失，三选一。
2. 本任务新增问题本任务内修复；既有问题记录并停止，不顺手修。
3. Docker / 真 PG / Redis 不可用时明确标"未执行"，不得静默跳过或记作通过。
4. 测试数量减少、跳过增加、架构测试空转（发现 0 类/0 模块）一律按失败处理。

### 0.3 编制期事实修正（相对 gap-assessment 的四处，已实测）

| # | gap-assessment 原表述 | 实测修正 | 对本方案的影响 |
|---|---|---|---|
| F-1 | otlp-proto 是"待删残留" | **是活依赖**：`backend/framework/pom.xml:117-118` 以 `protoSourceRoot=otlp-proto` 生成代码，`OtlpHttpExporter`（tracing/langfuse）主码消费；`Dockerfile:22-23` 构建期拷贝；`check-stray-dirs.py:76` 白名单登记 | 从 P0-2 挪到 P1-5b：改为"官方 opentelemetry-proto jar 替换自维护 proto" |
| F-2 | MCP fail-open 19 处待清理 | 真正属于蓝图 5.12"审批门 fail-open 开关"的只有 `GateOptions`/`Gate` 的 `RAGAGENT_AGENT_TOOL_APPROVAL_FAIL_OPEN` 环境变量（默认已 fail-close）；其余 15 处（Redis 锁降级、CSP 空策略、EnableRBAC=false、SQL 探测器 fail-open、限流 NOOP）是正当弹性语义 | P1-3 M-2 范围缩为一对类+测试，**不得**误删其余语义 |
| F-3 | gRPC net.devh starter 待替换 | `rg 'net\.devh|@GrpcClient'` 主码**零命中**——starter 在 app pom 被引入但无任何消费者（`io.grpc` 直用情况待 P1-5a 现场核实） | P1-5a 缩为"删除死重依赖"，无客户端改造 |
| F-4 | Sa-Token 为"既定下一步" | **2026-11-23 已有用户拍板：3-B 缓做**，触发条件=①C 端客户登录立项 ②多端会话管理需求 ③团队拍板与 furnace 对齐；且 W1 已拿走规则面收益，旧方案 K5（Redis 故障面扩大到控制台全挂）仍成立 | P1-1 改为"ST-0 重估 + 拍板门"结构；GO 后继承旧方案 WP3a~3e，不重新发明 |

---

## 1. 基线快照（2026-12-04）

| 项 | 当前值 |
|---|---|
| 分支 / HEAD | `v0.12.3` @ `b513bdf96`，领先 `origin/main` 77 个提交未推送 |
| 工作区 | 未提交：`GlobalExceptionHandler.java`（+12 行 client-abort 处理器）+ 未跟踪 `GlobalExceptionHandlerClientAbortTest.java` |
| 全量（BM-7 同日终验） | app 4730/0/0/1 · framework 241 · model-runtime 299/1 · retrieval-engine 158 · agent-engine 168 |
| 守卫 / 前端 / PG IT | 62 条全绿 · 前端 861+type-check+check:api+build · failsafe 41/0/0/0（报告门槛 20+9） |
| Boot / Modulith / ArchUnit | 3.5.16 / 1.4.14（api compile + core test）/ 1.4.2 |
| Go 残尾 | `orGoZero` 10 处调用（Feishu 连接器族）；`@RequestBody String`=0、`trimGo`/`GoJsonBindError`=0 |
| 四后缀类 | 活跃主码 8 个 `*Support`（762 行）；停用引擎 14 个 `*Ops`（D17 冻结面） |
| i18n | app-messages 920 键 × 7 语种 + 默认 en-US 手写源；`BizException` 字面量首参 0/88；inventory FORMS=expression:28（样本全部是内层码转发形态） |
| `Map<String,Object>` | 主码 1145（app 752 / retrieval 192 / agent-engine 87 / model-runtime 63 / framework 51） |
| 队列 | 15 个队列类（5 Redis*TaskQueue + 5 InProcess*TaskQueue + Abstract + 2 Wiring + QaQueue + WikiPendingQueue） |
| 检索基准 | `deploy/search-benchmark` 70 例×6 语种，pgroonga-bigram keyword recall@10=0.90625 / hybrid=0.921875 / negative_false_hit_rate=0.0，`all_repeats_stable=true`；corpus 为 fixtures.py 纯字面量（26 语料行 + 1000 噪声行） |

BM-7 终验距本方案编制当日完成；若执行开始时 HEAD 已前进或工作区变化，PRE-2 重跑基线后再开工。

---

## 2. 任务总览

| 任务 | 内容 | 体量 | 新依赖 | 风险 | 依赖关系 |
|---|---|---|---|---|---|
| PRE | 在途修复收编 + 基线 | 0.5h | 无 | 低 | 最先 |
| P0-1 | 检索回归门禁固化 | 1 天 | 无 | 低 | 无 |
| P0-2 | 四后缀与 Go 残尾清零 + ArchUnit 禁令 | 1 天 | 无 | 低 | 无 |
| P0-3 | i18n B15 收尾 | 1 天 | 无 | 中（金片纪律） | 无 |
| P0-4 | Map 分类棘轮 | 0.5 天 | 无 | 低 | 无 |
| P1-5 | 依赖收尾（net.devh + otlp-proto→官方 jar） | 0.5 天 | opentelemetry-proto | 低 | 无 |
| P1-2 | JobRunr 替换自研队列 | 3~4 天 | jobrunr 9.0.1 | 中高 | 无（P1-4 EV-0 结论弱依赖本批） |
| P1-3 | MCP 批（spike→cancelled→fail-open→SDK→Nimbus） | spike 0.5 天 + 2~3 天 | mcp-core 2.2.0、nimbus | 中（spike 定向） | 与 P1-1 无硬序，建议先于此 |
| P1-4 | 锁/缓存/事件决策批 | 0.5 天 | 无（默认登记偏离） | 低 | 建议在 P1-2 后 |
| P1-1 | Sa-Token（重估门 + WP3a~3e） | 门 0.5 天 + GO 后 3~5 天 | sa-token 1.46.0 | 高 | **停在拍板门**；GO 后放最后 |

每任务完成即提交并更新 §14 台账；P0 四项与 P1-5 相互独立，可按任意顺序穿插，但建议按编号走（P0-1 的 corpus 生成器最独立，适合作为热身）。

---

## PRE 在途改动处置（0.5h）

1. `git status` 逐文件确认在途改动归属：`GlobalExceptionHandler` 的 `AsyncRequestNotUsableException` 处理器与配套新测试。属此前会话的 client-abort 修复，**不覆盖、不重写**。
2. 验证其完整性：`mvn -B -pl backend/framework -am -Dtest='GlobalExceptionHandlerClientAbortTest' -Dsurefire.failIfNoSpecifiedTests=false test`，并跑 framework 全量（241）确认无连带影响。
3. 独立提交：

```text
fix(framework): 客户端断流按 DEBUG 记录，避免二次 HttpMessageNotWritableException
```

4. 建 `build/assessment/p0-p1-2026-12-04/` 证据目录（已 gitignore，不提交）。
5. PRE-2：若距 BM-7 终验超过一天或 HEAD 前进，重跑 §12 基线命令存证；否则引用 BM-7 台账并在 §14 注明。

---

## 3. P0-1 检索回归门禁固化

**目标**：把 `deploy/search-benchmark` 的一次性换库对拍固化为 `-Pit` 可复跑门禁，走**生产索引 + 生产检索 SQL**，断言 PGroonga 多语种召回下限。这是蓝图验收 #7 的落地形态（#8 e2e 按用户拍板挂起，本项不受影响）。

**非目标**：不删除、不改动 python 基准本身（它是换引擎/调参时的离线深评工具）；不做向量检索质量评估（pgvector 面归引擎既有测试）；不改任何主码。

### 3.1 步骤

1. **corpus 固化**：新增 `scripts/generators/gen-search-regression-corpus.py`（一次性生成器，入库保留供再生）：import `deploy/search-benchmark/fixtures.py` 的 `CORPUS`/`QUERIES`/噪声行逻辑，产出两份测试资产——
   - `backend/app/src/test/resources/search-regression/corpus.sql`：1026 行确定性 INSERT（chunk_id、lang、content、合成向量列——列集以 `chunks` 表实测 DDL 为准）；
   - `backend/app/src/test/resources/search-regression/expected.json`：70 条 `{id, lang, query, expected[], category}` + `thresholds` 段。
   生成器只做格式转换，语料与判定零改动（防止两套 corpus 漂移；fixtures.py 仍是唯一语义源）。
2. **阈值入库**：`thresholds` 从 `deploy/search-benchmark/results/latest/summary.json` 的 `pgroonga-bigram` 段逐语言抄录 keyword recall@10 记录值，写法为 `recorded`（证据值）+ `floor`（门限 = recorded − 0.05，且不低于绝对下限：th ≥ 0.60、zh ≥ 0.85、其余 ≥ 0.80）；全局 `negative_false_hit_rate == 0` 为硬断言。文件头注释写明 provenance（数据日期、镜像 tag、repeat=3、all_repeats_stable=true）。
3. **IT**：新增 `backend/app/src/test/java/com/ragagent/retrieval/SearchRegressionIT.java`（failsafe、`@Tag` 入 it profile，随 `RAGAGENT_PG_IT=true` 生效）：
   - 复用 `PostgresTenantIsolationInfra` 的容器 + 迁移执行模式；灌 `corpus.sql`；
   - **走生产路径**：调用 `PgVectorRetrieveRepository` 的关键词检索入口（固定 KB id + query + top_k=10），不得裸写第二套 SQL；租户上下文按现有 IT 模式设置（RLS 下能读到 chunks）；
   - 计算整体与逐语言 keyword recall@10、negative false hit；逐断言 floor；`hybrid` 若固化向量检索复现 recorded ±0.03（执行时实测一次决定），则同样断言 ≥ recorded −0.05，否则仅日志记录并在注释中登记"hybrid 不门禁"的原因。
4. **CI/报告对账**：failsafe 总数 41 → 42；核对 `verify-pg-tenant-isolation-reports.py` 的 20+9 门槛是下限式还是精确清单式——精确则同步登记，下限式仅记录。
5. `deploy/search-benchmark/README.md`（或目录内说明）加一行指针：权威门禁为该 IT，python 基准保留为离线对比工具。

### 3.2 红态探针

1. 临时把 corpus 中 `th-refund` 行内容替换为无关文本 → th 子断言必须红；恢复。
2. 临时将 thresholds 中全局 floor 抬至 1.0 → 必须红；恢复。
3. 探针不提交，恢复后 IT 复绿。

### 3.3 停止条件

- 生产检索入口无法在 IT 上下文以纯关键词模式调用（如强制要求向量参数）：退化为"repository 同源 SQL 直接执行"并登记偏差；仍不可行则停止上报。
- `chunks` 表 DDL 与 corpus 列集不兼容（如 NOT NULL 约束缺列）且无法用确定性补值满足：停止上报。

### 3.4 提交点

```text
test(retrieval): 检索回归门禁固化（PGroonga 多语种召回下限）
```

验收：`RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify` 中新 IT 绿；failsafe 42/0/0/0；全量 verify 不受影响（IT 不进 surefire 面）。

---

## 4. P0-2 四后缀与 Go 残尾清零

**目标**：蓝图验收 #1/#2 完全达成——活跃主码零 `Ops/Support/Helper/Facade` 后缀类、零 Go 兼容工具；并新增 ArchUnit 禁令防回流。

**非目标**：不动 D17 停用引擎的注册/停用语义；不改任何行为。

### 4.1 P0-2a orGoZero 去 Go 命名

`FeishuConfigCodec.orGoZero`（定义 `backend/app/.../feishu/core/FeishuConfigCodec.java:126`，javadoc :106 同步改）+ 10 处调用（`DriveConnector` 419/421/660、`WikiConnector` 500/509/550、`DocxFetcher` 94/97、`FeishuConfigCodec` 内部）。

1. 改名 `orEpoch`（语义：null → 1970-01-01 纪元回落；备选 `fallbackEpoch`，执行时定一个，全量替换一次完成）。
2. javadoc 中"Go 零值语义"叙事改写为中性表述（"缺失时间统一回落纪元，与未知区分"），`@link` 同步；改名后跑 `check-go-anchors`（它扫注释黑话，标识符改名不受影响，但注释里残留"Go"叙事会红）。
3. 验证：`mvn -B -pl backend/app -am test`（datasource 域测试面）+ 全量 verify。

### 4.2 P0-2b 八个 Support 类收编/改名

实测（LOC / 主码调用方数）：

| 类 | LOC | 调用方 | 处理 |
|---|---|---|---|
| `agentengine/react/AgentRunSupport` | 74 | 5 | 改领域名（按实际职责选 `AgentRunContext`/`AgentRunState` 类候选） |
| `agentmanagement/AgentRequestSupport` | 148 | 2 | 改名或并入唯二调用方（执行时按耦合度二选一） |
| `auth/system/ParserEngineOverridesSupport` | 28 | 2 | 小类：优先并入调用方；不可行则改名为实体复数形 `ParserEngineOverrides` |
| `channel/EmbedChannelSupport` | 161 | 4 | 改名（候选 `EmbedChannelPresentation` 类，按职责） |
| `datasource/SyncCursorSupport` | 36 | 3 | 改名（候选 `SyncCursorCodec`/`SyncCursors`） |
| `mcp/McpControllerSupport` | 61 | 6 | 改名（候选 `McpControllerPresenter`） |
| `model/ModelDebugFormSupport` | 109 | 2 | 改名或收编 |
| `session/qa/QaScopeSupport` | 145 | 7 | 改名（候选 `QaScopeResolver`） |

规则：改名必须语义化，禁 `Helper/Facade/Manager/Util` 换皮；单调用方且 ≤40 行才允许 inline 消类；inline 删类后同步刷新 package-info 计数并重跑 gen 脚本；javadoc 断链自查。

### 4.3 P0-2c 停用引擎 14 个 Ops 改名

14 类（doris 3、opensearch 3、qdrant 2、sqlite 2、tencentvectordb 2、weaviate 2）位于 D17 冻结面（不注册、不进下拉、不测试）。

- **默认方案 A（推荐）**：机械改名 `XxxWriteOps→XxxWriter`、`XxxSearchOps→XxxSearcher`、`XxxAdminOps→XxxAdmin`（AdminOps 语义为索引管理时用 `XxxIndexAdmin`），无逻辑改动；D17 语义（停用、零测试）不变。独立提交，可单独 revert。
- 备选方案 B：验收 #1 修订为"活跃主码无四后缀；D17 冻结面例外（附 14 类清单）"——**需要用户批准改蓝图验收条款**，仅当 A 在执行中发现隐性引用（反射/资源文件/基线）时升级为拍板项。

### 4.4 P0-2d ArchUnit 后缀禁令（防回流守卫）

1. 新增规则：主码（main roots，全五模块）`noClasses().haveSimpleNameEndingWith("Ops"|"Support"|"Helper"|"Facade")`，落点在 `backend/app/src/test/java/com/ragagent/arch/`（与既有 44 项架构测试同处；引擎模块主码通过 classpath 统一覆盖，若现有模式是每模块独立测试类则按现状落点）。
2. 若选 P0-2c 方案 A 则零例外；若 B 则携带例外基线（白名单文件 + 规则内显式引用，禁注释豁免）。
3. 红态探针：临时在主码加 `class ProbeOps` / `class ProbeSupport` → 规则红；删除后复绿。探针不提交。

### 4.5 提交点

```text
refactor(datasource): 飞书时间零值语义去 Go 命名
refactor(app): 八个 Support 协作者语义改名
refactor(retrieval): 停用引擎 Ops 后缀清理
test(arch): 主码 Ops/Support/Helper/Facade 后缀禁令
```

验收：全量 verify + 62 守卫 + 新 ArchUnit 规则绿 + 红态探针有效。oﬀed 注意：改名后 `check-go-anchors`、包基线、gen 产物如有计数变化全部同步（守卫换锚四件套坑）。

---

## 5. P0-3 i18n B15 收尾

**目标**：按 `error-message-i18n-implementation-2026-11-27.md` B15 原文完成：删旧设施、expression 归位、注册完整性验证、翻译校对状态如实登记、终验。

**范围修正（实测）**：inventory `FORMS=expression:28` 的样本全部是**内层码转发形态**（`err.code()` 透传内层 `BizException`、`reasonCode(result.reason())` 映射、`TenantRbacException` 内部传码），不是缺 key 的动态拼接。因此本项是核对+登记工作，不是 28 处重写。

### 5.1 步骤

1. **28 处 expression 逐点核对**：对每处确认内层 code 的来源类型已注册（DomainCode 实现或既有 BizException）。产出处置表（文件/行/内层类型/判定）：
   - 转发合法 → 升级 `error-i18n-inventory.py` 支持 `--allowlist`（登记文件+行号或稳定签名），使 `FORMS=expression:0（allowlist 外）`；
   - 确属未注册动态码 → 修为静态注册码（预期 ≤ 个位数；超出即停止上报）。
2. **删除旧设施**（B15 第 1 条）：从 B1/B2/B14 台账核对设施清单——迁移期纯文案 API、旧全局 ErrorCode、`ErrorResponseCodeMapper` 的旧码残留分支。逐项 `rg` 确认零主码调用后删除；删除前先跑相关契约测试，删除后 `contract.refresh=false` 跑全量，**预期金片零 diff**——出现 diff 即停止排查（说明有对外依赖被断）。
3. **注册完整性**（B15 第 2 条）：核对/补齐结构测试（framework 3 + app 2 骨架已建于 B0）：每个注册码可派生唯一 `code_<码>`、默认英文非空、7 语种 key 集合与默认 bundle **完全一致**、占位符一致、en_US 显式请求与默认结果一致。
4. **校对状态**（B15 第 3/4 条）：默认英文 + zh-CN 由用户人工校对（本方案只提供对照清单 `docs/internal/plans/error-i18n-baseline/proofing-status.md`：逐语种/逐域抽样表 + 状态列）；zh-HK/es-ES/pt-BR/ru-RU/ru/th-TH 机器稿如实标"机器译文、未校对"。**Agent 不得把机器翻译标记为人工校对完成；只交付"工程完成"状态，"发布完成"待人工校对**。
5. **终验**：`mvn -B clean verify` + 62 守卫 + 前端 `npm test / type-check / check-i18n / scan-i18n-gaps` + HANDOFF 登记。

### 5.2 红态探针

1. 从任一 locale 文件删一个 key → 对称测试红；恢复。
2. 主码加一个未注册码的 `BizException.of(...)` → CodeCache/守卫红；恢复。
3. 加一处字面量首参 `BizException("...")` → `check-exception-semantics` 红；恢复。

### 5.3 提交点

```text
refactor(errors): B15 删除迁移期旧设施并归位 expression 形态
docs(errors): 七语种校对状态与 B15 终验记录
```

停止条件：旧设施删除引发金片 diff；28 处中出现无法归位也无法 allowlist 的真动态码（如外部系统回码）→ 单列登记交用户裁决。

---

## 6. P0-4 Map<String,Object> 分类棘轮

**目标**：让 1145 处 `Map<String,Object>` 从"不可见债务"变成"已分类 + 只减不增"的受控面。**本批不修任何一处**（修在哪、何时修由分类结果决定，预期进 P3/后续专项）。

### 6.1 步骤

1. **聚类报告**：新增一次性工具 `scripts/tools/map-triage-report.py`（tools 目录约定：完成后删除或归档）：按 文件×方法 聚合、按目录特征预打标五类——A 外部协议载荷（SSE 事件、provider 透传）/ B 动态配置（租户配置列）/ C SQL 返回 Map / D Jackson 反序列化边界 / E 内部拼装。
2. **人工 triage**：逐簇核验预打标，产出 `docs/internal/plans/map-triage-2026-12-04.md`：每簇类别、代表样例、处置（豁免登记 / 改造清单）。**C 类（SQL 返回 Map）单独成表**——违反蓝图 5.11.6，改造清单落 P3 候选（统计聚合类按蓝图原文属合法例外）。
3. **棘轮守卫**：新增 `scripts/checks/check-map-budget.py` + `scripts/baselines/map-usage.baseline.json`：按模块计数上限=今日实测（framework 51 / model-runtime 63 / retrieval-engine 192 / agent-engine 87 / app 752），超出即红；`--write` 只收紧。登记 `run-guards.sh`（62→63）+ `scripts/README.md` 计数。
4. 红态探针：在非豁免模块临时加一处 `Map<String, Object>` → 守卫红；恢复。若后续真需要新增（如新外部载荷），按簇评审后从对应模块预算内消化（上限不放松）。

### 6.2 提交点

```text
feat(guards): Map 使用分类台账与模块预算棘轮
```

验收：63 守卫绿；triage 文档落盘；守卫红态探针有效。

---

## 7. P1-5 依赖收尾（net.devh + otlp-proto → 官方 jar）

**目标**：兑现蓝图 5.9 两项选型（gRPC 去 starter、删自维护 `otlp-proto` 改官方产物），全部是**死重删除或等价替换**，零行为变化。

### 7.1 P1-5a net.devh starter 删除

1. 现场核实：`rg 'io\.grpc' backend --type java` 主码命中清单 + `mvn -B -pl backend/app dependency:tree -Dincludes='net.devh:*'`。
   - 若 docreader 客户端为手写 `ManagedChannel`（starter 零消费）：直接删 app pom 的 starter 依赖与根 pom `grpc-client-spring-boot-starter` 版本条目（149-153 段）。
   - 若发现 `io.grpc` 主码零命中（docreader 实际走 HTTP）：gRPC 三件套（starter/grpc-protobuf/grpc-stub）与 protobuf 生成插件里 docreader 相关段一并清理——**此分支先停止上报**（牵涉 `docreader.proto` 生成链，改动面超本任务）。
2. 启动冒烟（`scripts/dev/ci-smoke.sh`）验证无自动装配缺失（starter 的自动配置即使注册过 bean，零消费则删除后无感）。

### 7.2 P1-5b otlp-proto → 官方 opentelemetry-proto jar

1. 根 pom dependencyManagement 增 `io.opentelemetry.proto:opentelemetry-proto`（1.x 线，以 Central 实测锁定）；framework pom 引入，替换自生成。
2. `OtlpHttpExporter` import 改官方生成类（同一 proto、同版本 schema，包路径 `opentelemetry.proto.*`，预期仅 import/GAV 变化）；逐字节语义对拍由其既有测试覆盖（无测试则补一条 encode 断言用例，输入样例 trace 断言输出与旧实现一致——迁移前先录一份实际输出作为对照）。
3. 删 `backend/framework/pom.xml:117-118` protoSourceRoot 配置与 protobuf-maven-plugin 的 OTLP 段（docreader proto 生成段在 app pom，不受影响，执行时确认）；删 `otlp-proto/` 目录（4 文件）；`Dockerfile:22-23` 注释与 `COPY otlp-proto` 行更新；`check-stray-dirs.py:76` 白名单删 `otlp-proto` 条目；`fully-qualified-names.baseline.json:320` 若锚 OtlpHttpExporter 内联 FQN 计数变化，走守卫 `--write` 收紧。
4. 全量 verify + 冒烟（Langfuse 导出链路）。

### 7.3 提交点

```text
refactor(build): 移除 net.devh starter 与自维护 OTLP proto
```

停止条件：官方 jar 生成类与自生成类包名/序列化不兼容（版本对不上）→ 上报版本矩阵；docreader 分支触发（7.1a 第 1 步第二情形）→ 停止。

---

## 8. P1-2 JobRunr 替换自研队列

**目标**：蓝图 D19——后台任务入队与业务写库**同事务**（不丢任务）、自带重试/失败列表/定时任务/管理面板；worker 执行前按任务参数设置租户上下文；删除 Redis 任务队列族。

**版本**：`org.jobrunr:jobrunr-spring-boot-3-starter` 9.0.1（执行时以 Central 与 Boot 3.5.16 实测复核；9.x 相对旧方案时代跨了大版本，API 以官方文档实测为准）。

### 8.1 JR-0 队列清单与定性（0.5 天）

15 个队列类逐个定性（入队点/消费点/重试语义/事务耦合/现有测试），预期分类：

| 类 | 预判 | 处置 |
|---|---|---|
| `Redis{ChunkExtract,DataSourceSync,MemoryExtract,QuestionGeneration,WikiIngest}TaskQueue` + `AbstractRedisKnowledgeTaskQueue` + 2 个 `*TaskQueueWiring` | 后台任务队列（Redis Stream/轮询） | 切 JobRunr |
| `InProcess*TaskQueue` ×5 | 测试替身语义 | **下沉 testFixtures**（见 JR-3） |
| `WikiPendingQueue` | wiki ingest 的 pending-op 编排（`WikiIngestSettler/Service` 消费） | 按 JR-0 实测定性：任务队列→切；域内状态机→保留并登记 |
| `QaQueue` | channel/im 轮次编排（消费全在 `channel/service/im` 族） | 预判**非**后台任务队列（运行时协调），保留并登记；若实测定性相反则纳入 |

产出：`docs/internal/plans/jobrunr-migration-2026-12-04.md`（JR 台账，执行时新建）附清单表。**QaQueue/WikiPendingQueue 的定性结论写明证据（调用链），不许拍脑袋。**

### 8.2 JR-1 依赖、存储与建表策略

1. 根 pom 版本属性 + app 引 starter；`SqlStorageProvider` 用现有 DataSource（starter 自动检测）。
2. **建表策略（默认 A）**：JobRunr 启动自建 `jobrunr_*` 表。必须同步：
   - `tenant-table-classification` 登记为系统表（非租户表，不挂 RLS）；
   - TenantLine ignoreTable 清单登记（落点：`TenantLineSqlHandler.ignoreTable` 的现有数据来源处——共享目录/忽略集合配置，执行时定位并扩展；**漏登则 TenantLine 会给 jobrunr SQL 注 tenant_id 而 jobrunr 表无此列，启动即炸**——这是本批第一坑）；
   - 核对 `check-schema-parity` / `check-tenant-rls-policies` / `SchemaBaselineContractTest` 对运行时新建表的行为——只认 migrations 产物则无感；扫库表全集则登记或转 B。
3. **备选 B**：jobrunr DDL 固化为 `migrations/versioned/V3__jobrunr.sql`（V1 checksum 冻结不可动；照抄官方 DDL）+ `jobrunr.database.skip-create` 等价配置。**B 涉及新增迁移文件 → §13 拍板项 3**。
4. worker/入队开关：`jobrunr.background-job-server.enabled` 与 `jobrunr.background-job-client.enabled` 作为 api/worker 角色的配置位（单实例全开=现状行为）；部署级角色拆分留部署批，本批只保证开关可用并在冒烟验证两种配置。

### 8.3 JR-2 任务定义与租户上下文

1. 每个任务类型一个 `JobRequestHandler`（或 `BackgroundJobRunner` 直挂）：参数 record 化（tenantId + 业务 id）；handler 首行设置 `TenantContext`，finally 清理。
2. **已知坑**：ForkJoin/parallel stream 不继承 ThreadLocal（记忆有案）——handler 内若并行，用 `TenantScope.run` 包裹；写一条 IT 断言租户上下文在 handler 内可见。
3. 入队点替换：原 `queue.push(...)` → `backgroundJobScheduler.enqueue(req)`，与业务写在同一 Service 事务方法内（兑现"同事务入队"）；删除 Redis 消费者/轮询循环/心跳/死信自研逻辑。

### 8.4 JR-3 测试面策略（InProcess 队列去向）

**推荐 C：端口 + 替身下沉**。现 `InProcess*TaskQueue` ×5 即测试替身语义：
- 定义（或复用现有）`TaskQueue` 端口接口，主码只注册 JobRunr 实现；
- `InProcess*TaskQueue` 迁 `backend/app/src/testFixtures`，供 H2 单测/无 PG 环境作替身；主码队列类清零（兑现蓝图"删除自研队列"的主码面）。
- 若执行时实测 JobRunr+H2 单测开销可接受（建表+轮询线程不污染单测网格），也可直接删替身——以 Surefire 时间与测试稳定性实测数据决定，记录于 JR 台账。

### 8.5 JR-4 面板与运行时视图

1. JobRunr dashboard：默认启用并挂入 admin 鉴权面（servlet filter 接现有会话校验）+ frame-ancestors 核对；路径变化过 `check-route-policy` 对账行为需实测（非控制器路径，守卫可能不在对账范围——实测后登记说明）。接入成本高则默认关闭+文档，**§13 拍板项 4**。
2. `SystemController` 的 `runtime-queues`/`runtime-tasks` 响应：**wire 形状零变化**，数据源改 JobRunr `JobStats`；OpenAPI 金片不漂移；无法等价填充的字段如实置空并在台账登记。

### 8.6 验证与探针

- 全量 verify（替身保单测面）+ `RAGAGENT_PG_IT=true -Pit` 全绿 + 冒烟（开/关 worker 两种配置各一次）+ ingest 相关 IT（chunk/wiki/datasource/memory/question 既有用例全部跟着新链路跑）。
- 红态探针：①入队 tenant A 的任务，handler 断言上下文租户==A（去掉 set 必红）；②一个必抛异常任务断言 JobRunr 重试计数；③同事务回滚时任务不入队（业务行回滚 → jobrunr_jobs 行也回滚）——这是"同事务"语义的直接证明，必须有。
- 依赖树存证：确认 jobrunr 无越界传递依赖（Jackson 版本冲突尤其核对，Boot BOM 管理）。

### 8.7 提交点

```text
feat(tasks): 引入 JobRunr 存储与执行基座
refactor(tasks): 五套知识任务队列切轨 JobRunr
refactor(tasks): 删除 Redis 任务队列族与替身下沉 testFixtures
feat(system): 运行时任务视图与管理面板接 JobRunr
```

停止条件：建表策略 A 与 schema/租户守卫冲突且登记无法化解（转 B 需拍板）；某队列定性为"任务队列"但其消费者语义（可见性窗口/顺序保证）在 JobRunr 无等价（停止单列该队列）；H2 单测面崩坏且端口模式受阻。

---

## 9. P1-3 MCP 批

**目标**：蓝图 5.12 目标 2/3/4/6——官方 SDK（D26，spike 前置）、用户停止通知服务端、删除 fail-open 开关、Nimbus（D27）、连接池 Bean 化。

**版本**：`io.modelcontextprotocol.sdk:mcp-core` 2.2.0 + Nimbus `oauth2-oidc-sdk` 11.x（均执行时锁）。**注意**：SDK 2.x 相对蓝图时代（0.x 线）跨了大版本，且 2.2.0 引入"无握手 stateless 模式"的新 spec draft——spike 必须确认可配置回 2025-11-25 协议（带 initialize），与现存 MCP 服务端互通。

### 9.1 M-0 spike（0.5 天，独立报告）

验证清单（蓝图 D26 原文两条 + 扩展三条）：
1. 每跳 SSRF 校验：自定义 HttpClient/transport 工厂挂 `SsrfGuard`，重定向每一跳都过校验；
2. OAuth 令牌按用户身份逐请求注入（header/requestInterceptor 定制点）；
3. 协议代际：2025-11-25（initialize 握手）兼容模式确认；
4. 取消：close/cancel 路径是否自动发 `notifications/cancelled`，不发时能否手动补发；
5. 生命周期：会话池化（Caffeine 键=服务+用户+配置版本）、过期回调关闭连接的可行性。

产出 `docs/optimization/spikes/2026-12-04-mcp-java-sdk-spike.md` + 采纳/退回结论。**任一关键项不通过 → 退回自研**（D26 原文），此时 M-3 改为"自研补缺口清单"小批（cancelled 已含于 M-1；list_changed/进度/结构化输出按 5.12 逐项补或登记不做）。

### 9.2 M-1 notifications/cancelled（无论 spike 结论都做）

1. 用户停止路径（session stop / steer 停止触发的 `ToolCancellation`）→ 对在途 MCP 调用发 `notifications/cancelled`（自研客户端：`McpClientManager` 会话加发送方法；SDK：对应 cancel API）→ 再关流。时序：通知先于 close。
2. 测试：stub MCP server（mcp 域既有测试设施，执行时定位）记录通知到达与后续 close；断连后调用按既有语义收束（不新增对外行为变化）。

### 9.3 M-2 fail-open 开关删除（缩小后范围）

只删 `GateOptions`/`Gate` 的 `RAGAGENT_AGENT_TOOL_APPROVAL_FAIL_OPEN` 环境变量开关（现默认 fail-close；审批已持久化 `mcp_tool_approvals`，Redis PubSub 已 0 引用，开关无存在理由）。策略查询失败一律 fail-close。**其余 15 处 fail-open 注释/语义（Redis 锁降级、CSP 空、EnableRBAC、SQL 探测器、限流 NOOP）是正当弹性设计，明确禁碰**（编制期已逐条核过，见 §0.3 F-2）。改锚既有"查库失败→要求审批"测试。

### 9.4 M-3 SDK 采纳（M-0 GO 后）

分三提交，界面交互零变化：
1. **Bean 化与连接池**：`McpClientManager` 退出 static/手写读写锁，改 Spring Bean + Caffeine 池（键=服务 ID+用户身份+配置版本，过期回调关连接）；`McpHttp` 的 `static volatile SsrfGuard` 加 setter 形态一并 Bean 化。
2. **传输层换 SDK**：自研协议客户端退役；保留 mcp 域真正职责（服务配置、凭据、令牌、审批记录）；工具包装/目录/发现工具不动（留 agenttools，Modulith 公开面不变则 `verify()` 稳；若确需搬包，走等价结构调整 + allowedDependencies 同步，逐项登记）。
3. **取消接线**：SDK cancel 路径接 `ToolCancellation`（若 M-1 已在自研实现上完成且 M-3 换 SDK，则迁移到 SDK API，断言不回退）。

### 9.5 M-4 Nimbus（D27）

1. spike 补项：Nimbus 对 RFC 9728（受保护资源元数据）的支持面，不支持部分在适配层补齐。
2. 范围：auth 域 OIDC 后台登录 + mcp 域 OAuth 客户端两处手写流程收编到 Nimbus；状态存储与回调端点保留。**会话 JWS（jjwt，L3 产物）与本项无关不动**；`OidcContractTest` 金片零漂移。
3. 独立提交、独立回退；若 OAuth 流程测试面发现未登记契约依赖 → 停止上报。

### 9.6 提交点

```text
feat(mcp): 用户停止时通知服务端（notifications/cancelled）
refactor(mcp): 删除审批 fail-open 环境开关
refactor(mcp): 协议客户端接官方 SDK 与连接池 Bean 化
refactor(oauth): OIDC 与 MCP OAuth 收编 Nimbus
```

停止条件：M-0 关键项不通过（退回自研路径）；M-3 搬包触发 Modulith 新公开面需求（逐项上报）；M-4 金片漂移。

---

## 10. P1-1 Sa-Token（重估门 + 继承执行）

**性质**：本任务是**拍板门任务**。2026-11-23 用户已拍板 3-B 缓做（触发条件：①C 端客户登录立项 ②多端会话管理需求 ③团队拍板与 furnace 对齐）；本方案把它列入 P1 序列，即是把"触发条件③"交还用户确认。**ST-0 结束必须停下等拍板，不得直接开工迁移。**

### 10.1 ST-0 重估（0.5 天）

产出 `sa-token-migration-2026-11-22.md` 的 v2 修订段（追加，不改原文），内容：

1. **现实快照更新**（旧方案编制于 W1/L 系列之前）：
   - 已变：规则面已由 W1 收口（`config/route` 统一策略 + `check-route-policy` 守卫 + 1422 金片）；L 系列已落（L2 会话归属/claim、L3 标准 JWS、L4 登录模式、L6 只递票）；Modulith 17 域零违例（auth/customer/channel/session 边界已稳定）；passports/customers 表已入 V1、widget 代客登录走 Embed token。
   - 未变：jjwt 0.12.6 仍是会话主链（4 文件影响面）；`auth_tokens` 表仍存；三 StpLogic 号位未立。
2. **触发条件逐一评估**：①C 端客户登录未立项（widget 是代客登录，非访客自主登录）——未触发；②多端会话管理无新需求——未触发；③团队拍板——**即本门**。
3. **代价表**（给用户的数据支撑）：收益=与 furnace 团队习惯对齐、三 StpLogic 完整形态、踢下线/会话管理开箱；代价=K5（Redis 故障影响面从 embed/限流扩大到控制台全挂——无状态 JWS 现状不受影响）、3~5 天体量、金片 token 值更新量（AuthContractTest 族）、L3 刚标准化的 JWS 语义将随 token 形态一起切（行为等价矩阵的"允许变化面"覆盖，但 L 系列回归面要重跑）。
4. **结论倾向（编制者立场，供拍板）**：结构收益已被 W1/Modulith 拿走，K5 代价真实存在；若无"与 furnace 对齐"的团队刚需，**维持缓做+登记偏离**是更小代价选项；若对齐刚需成立，按旧方案 WP3a~3e 执行（该方案已含 8 项拍板推荐 D1~D8、行为等价矩阵、K1~K10 坑表、双锚 diff=0 机器证明法，无需重新设计）。

### 10.2 GO 后执行（继承旧方案，仅列现实微调点）

按 `sa-token-migration-2026-11-22.md` §4 WP3a~3e 原样执行，微调四点：

1. **L3 交互**：D3 全删 jjwt 的原评估须复核——沙箱 WS 票据（`SaTempUtil` 承接）与会话 JWS（L3 产物）分开评估；若用户要求保留 JWS 形态，D3 退为"jjwt 留守会话签名，Sa-Token 管生命周期"，在 v2 段登记。
2. **auth_tokens DROP**（D6）：V1 checksum 冻结 → 走 `V3`（或顺延号）增量迁移；schema 守卫对 DROP TABLE 的支持先核实（有 DROP COLUMN 先例 V14）；**新增迁移文件 → §13 拍板项 7 一起批**。
3. **Modulith**：auth 域内部替换不动公开面则 `verify()` 稳；WP3d 的 5 类迁 `auth/api` 会新增跨域边——BM-3 后 allowedDependencies 是显式矩阵，**迁移方案的 P5（域边爆炸预案）按 Modulith 声明逐项落地**，边数增量 >10 提级。
4. 版本锁 1.46.0 不变；启动冒烟双向钉（自动装配意外生效/失效，WP3a 原步骤）。

### 10.3 提交点（GO 后）

继承旧方案五批提交信息（WP3a~3e 对应 `feat(auth): ...`/`refactor(auth): ...` 序列，执行时按其 §4 原文）。

停止条件：拍板门未过（本批关闭，仅交付 ST-0 v2 修订）；迁移中 JWS/会话语义无法在不 fork Sa-Token 内部的前提下保持行为等价矩阵 → 中止并 revert。

---

## 11. P1-4 锁/缓存/事件决策批

**性质**：证据 + 决策批，默认产出 ADR 与偏离登记，**不盲改代码**。三项各自独立，任何一项证据推翻默认推荐 → 单列拍板。

### 11.1 LK-0 分布式锁：默认登记偏离（不引 Redisson）

1. 证据：8 个锁类使用地图（`RedisDistributedLock`/`RedisLockHandle`/`RedisWiki{Finalize,Slug}Lock`/`InProcessWiki*Lock`/`MemoryLockedOperations`/`MemorySubjectLock`）——自研已具备互斥+租约+心跳+fail-open 降级语义（`WikiRedisWiring` 注释在案）。
2. 对照表：Redisson 收益（注解化、watchdog 标准化、可重入规范）vs 代价（替换面 8 类+调用点、新依赖、行为回归验证）；结论与理由入 ADR。
3. ADR（三行式：背景/决策/触发重评条件）落 `docs/internal/plans/p1-lock-cache-events-decisions-2026-12-04.md`。**注意**：若 P1-1 GO 且 D2 选 Redis 会话，sa-token-redis-jackson 与 Redisson 互不捆绑，本偏离仍独立成立。

### 11.2 CA-0 两级缓存：默认不立项

1. 证据：`rg Caffeine` 主码零命中；租户级客户端注册表（模型/向量库/OSS 按租户+配置版本缓存）现状按蓝图 5.3 三件套核查（执行时对 `model-runtime` 注册表与 storage 域逐个确认形态）。
2. 结论：无多副本延迟痛点的实测证据，不立项；ADR 写明触发条件（多副本部署后热路径 RTT 实测超阈值、或出现跨副本一致性缺陷）。

### 11.3 EV-0 事件发布登记表：JobRunr 落地后重估

1. 扫描蓝图 5.5.5 违反面：`rg 'AFTER_COMMIT|TransactionSynchronization|afterCommit'` 主码清单 + 事务内外部调用抽样（重点：入库完成后的通知/记忆抽取触发/审计写入）。
2. 分析：JR 批的"同事务入队"已覆盖**任务型**提交后动作的可靠投递；Modulith events（`spring-modulith-events-*`）是**域反应型**事件，当前无消费场景清单。
3. 默认决策：继续维持 BM 批排除令（不引入 events 工件），ADR 登记重评条件（出现 ≥2 个真实"提交后域反应"用例时重评）。
4. 若扫描发现确凿的"事务内外部调用"（蓝图明令禁止的形态）：**最多修 2 个最重用例**（改 AFTER_COMMIT 或经 JR 任务化），其余登记另立项——防 scope creep。

### 11.4 提交点

```text
docs: 锁/缓存/事件三项选型决策与偏离登记
```

（若 11.3 触发小修，另立独立提交 `refactor(...)`，与决策文档分开。）

---

## 12. 全局验收矩阵

每任务完成后跑对应子集；**P0 全部完成、P1 每大项完成**时跑全量一轮：

```bash
export JAVA_HOME=$(...)   # brew openjdk@21
mvn -B clean verify; echo ${PIPESTATUS[0]}
bash scripts/run-guards.sh
python3 scripts/tools/error-i18n-inventory.py      # P0-3 前后各一次
RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify
python3 scripts/dev/verify-pg-tenant-isolation-reports.py backend/app/target/failsafe-reports
bash scripts/dev/ci-smoke.sh
mvn -B dependency:tree -Dincludes='org.jobrunr:*,io.modelcontextprotocol.sdk:*,com.nimbusds:*,io.opentelemetry.proto:*'   # 引入新依赖的批各存一次
cd frontend && npm test && npm run type-check && npm run check:api && npm run build && npm run check-i18n && npm run scan-i18n-gaps
```

对账要求：测试数与 PRE 基线逐模块对比，减少/跳过必须解释；守卫数 62 → 63（P0-4）只增不减（除 §13 已批准例外）；failsafe 41 → 42（P0-1）；前端契约仅 P0-3 允许 zero-diff 验证。

---

## 13. 拍板项（执行中需用户确认，默认动作已给出）

| # | 决策点 | 默认动作 | 触发时机 |
|---|---|---|---|
| 1 | P0-2c 停用引擎 14 Ops：改名（A）vs 验收例外登记（B） | A 机械改名 | P0-2 开始前可确认，或按 A 执行 |
| 2 | **P1-1 Sa-Token GO / 继续缓做** | 无默认——ST-0 交付代价表后**必停** | ST-0 完成 |
| 3 | JobRunr 建表策略 B（V3 增量迁移文件） | A 自建 + 守卫登记；A 不通才触发 B | JR-1 |
| 4 | JobRunr dashboard 接入 admin 面 | 接入；成本高则关闭+文档 | JR-4 |
| 5 | MCP M-0 spike 采纳/退回 | 按 D26 原文：关键项不过即退回自研 | M-0 完成 |
| 6 | P1-4 三 ADR 偏离确认 | 登记偏离（不引 Redisson/不立项两级缓存/不引入 events） | P1-4 完成 |
| 7 | B15 旧设施删除引发金片 diff；auth_tokens DROP 迁移文件 | 均停止上报 | 出现即停 |

---

## 14. 实施台账（执行 Agent 填写）

### 14.1 任务记录

| 任务 | 状态 | 提交 SHA | 实际验证 | 遗留/偏差 |
|---|---|---|---|---|
| PRE | 完成 | `a510e66c6`（在途修复，前一会话已提交） | 基线重跑 2026-12-04：framework 242/0/0/0、model-runtime 299/0/0/1、retrieval 158、agent-engine 168、app 4730/0/0/1；BUILD SUCCESS | framework 241→242（client-abort 新测试）；HEAD 已前进 3 提交 |
| P0-1 | **用户拍板跳过** | — | 生成器/IT 已删除；未进入提交 | 验收 #7 仅保留离线 `deploy/search-benchmark`；偏差见 §14.4 D1/D2/D3 |
| P0-2a | 完成 | `2b56e3d71`、`eb3a4f18e` | Feishu 35 测试；framework 4 / app 120；守卫绿 | `orGoZero→orZeroTime`（非 `orEpoch`）；顺带清 `parseGoDuration*`/`isGoBlank`/`formatGoFloatF`/`EmbeddingStatusLine.go` |
| P0-2b | 完成 | `8429e5b86` | 两模块编译 + `AgentRequestAssemblerTest`/Feishu 36 测试；守卫绿 | 8 类改名，零逻辑变化；`AgentRunContext` 已存在故用 `AgentRunTelemetry` |
| P0-2c | 完成 | `3037c86ae` | `ArchitectureRulesTest` 25/25；四个 path-keyed 基线等值换锚 | `--write` 拒绝把改名当新增，手工移锚后 check 模式绿 |
| P0-2d | 完成 | `92fe963bf` | 规则绿；`ProbeSupport` 红态探针精确触发、删除后复绿 | 定向命令必须 `-am`，否则 m2 旧 jar 造成假阳性 |
| P0-3 | 完成 | `975422a32`、`747dd3502` | allowlist 门禁 `expression:0`（28/28）；`DomainCodeMessagesTest` 2/2（含 en_US 等价）、`AppMessagesStructureTest` 2/2、`FrameworkMessagesStructureTest` 3/3、`CodeCacheTest` 5/5 | B15 删除旧设施已由 `79173b53c` 完成，本项只剩 allowlist + 校对状态 + 终验 |
| P0-4 | 完成 | `9d66a4ce7` | `check-map-budget` 绿；红态探针 app 753>752 红后复绿；`run-guards.sh` 63 条 EXIT=0 | 分诊文档落盘；C 类 SQL 返回 Map 0 处 |
| P0 终验 | 完成 | — | 2026-12-05 `mvn -B clean verify`：app 4732/0/0/1、framework 242、model-runtime 299（跳1）、retrieval 158、agent 168；守 63；前端 861 + 全检查 + build；冒烟 `/health=200`、文档 404 | 真 PG IT 41 未变（P0-1 跳过） |
| P1-5a/b | 完成 | `651e893b7` | 依赖树 net.devh 零残留、grpc 全 1.66.0；OTLP 金样 sha256 切换前后逐字节一致（LEN 431）；`OtlpHttpExporterTest` 5/5、`DocReaderClientTest` 5/5；full verify 243/299(跳1)/158/168/4732(跳1)，63 守卫，冒烟绿 | OTel proto 选 1.3.2-alpha（protobuf 3.x 线）而非最新 1.7.0-alpha（protobuf 4.x，与仓内 3.25.5 冲突）；starter 删除后需显式 4 个 grpc 依赖，不能裸删 |
| P1-2 JR-0 | 完成 | `d6d9f9f82` | 27 个相关类定性、入队点、映射与风险落盘 `jobrunr-migration-2026-12-04.md` | JR-1 前置：同事务入队 spike、建表/租户登记、Jackson 版本 |
| P1-2 JR-1 | 完成 | `2bcc2fca9`、`517c69e8a`、`5bb0ab24a` | JobRunr 9.0.1 + V3 5 系统表（S 类）+ V4 outbox；full verify app 4735/63 守卫；app failsafe 42/0/0/0（含 JobRunrStorageIT）；`SchemaBaselineContractTest` 63 表 0 mismatch；H2 同事务 3/3 | **OSS 无 Spring 事务集成**（Pro 功能）→ 用户拍板 A：outbox + JobRunr；relay/队列切换进 JR-2 |
| P1-2 JR-2 | 完成 | `018c76106`·`e40df7f2a`·`b07b3a12c`(relay 装配修复) | outbox relay + `OutboxJobRequestHandler`；memory/chunk/question/wiki/datasource 五队列切 outbox；outbox 状态机 pending→dispatched→sent/dead；handler 2/2、真 PG 去重/延迟 IT 2/2 | TaskID 合并靠 pending/dispatched 唯一索引；重试预算随 job |
| P1-2 JR-3 | 完成 | `018c76106` | Redis/InProcess 队列族与 `RetryPolicy`/`RedisTaskQueueCore` 删除；H2 测试以 mock 端口为主，未保留替身 | 无替身下沉；JobRunr+H2 不启用 |
| P1-2 JR-4 | 完成 | `e55baf3a9` | `SystemAdminController` runtime 概览改读 JobRunr `JobStats`（聚合单行 `jobrunr`），任务页按状态分页读 JobRunr job；`RuntimeJobViewServiceTest` 4/4、SystemContract 19/19、OpenAPI 快照 2/2 零漂移、真 PG `JobRunrStorageIT` 2/2（含 stats/tasks 投影）；dashboard 默认关闭 | `retry` 无独立状态置 0、`latency_ms`/`memory_usage_bytes` 置 null；删除/取消/立即执行/清空死信仍 503（响应形状未定） |
| P1-3 M-0 | 完成（退回自研） | `eb269be74` | `docs/optimization/spikes/2026-12-04-mcp-java-sdk-spike.md`：2.2.0 legacy 支持 2025-11-25；OAuth 注入/池化可；**逐跳 SSRF 与 cancelled 不支持** | 按 D26 退回自研；M-3 改为自研缺口小批，不引入 mcp-core |
| P1-3 M-2 | 完成 | `f27e43879` | `GateTest` 23/23；GateOptions 去 failClose 字段/环境查找；失败一律 fail-close | 其余 15 处弹性语义未动（编制期已核） |
| P1-3 M-1 | 完成 | `54eb3c468` | `McpClientProtocolTest` 20/20（含取消用例：服务端收到 cancelled，requestId 一致） | 通知用不带取消的 ctx 发送；`removeCancelListener` 防泄漏 |
| P1-3 M-3 | 完成（自研缺口登记） | docs | `2026-12-05-mcp-self-developed-gaps.md`：cancelled 已做；list_changed/进度/结构化输出登记不做 | D26 退回自研后的收口 |
| P1-3 M-4 | 完成（不适用） | `bd50ed136` | `2026-12-05-nimbus-oidc-assessment.md`：auth OIDC code exchange/discovery 未实现、mcp 无 JWT/JWKS 校验 | 无可替换的 JOSE 流程；不引入 oauth2-oidc-sdk（D20） |
| P1-4 | 完成 | `9e13902e6` | 三 ADR 落盘 `p1-lock-cache-events-decisions-2026-12-04.md`；Caffeine 0 命中、afterCommit 2 处业务落点、无 Modulith events 工件 | 决策：不引 Redisson / 不立项两级缓存 / 暂不引入 events；重评条件已写 |
| P1-1 | 完成（GO 后执行） | v0.12.5 分支 | 用户 2026-12-05 拍板 GO：`UserTokenService` 双逻辑会话；jjwt 清零（含 CustomerIdentityToken/api-principal test-token 的 `Hs256Jws`）；V6 DROP auth_tokens；OIDC state 密钥改 `RAGAGENT_AUTH_OIDC_STATE_SECRET`；auth 契约全绿 | 记录见 `sa-token-migration-2026-11-22.md` §10；偏离 D22~D25（不引 starter/双逻辑/扩大 jjwt 面/沙箱票据无调用点） |

### 14.2 测试数量对账

| 范围 | PRE 基线 | 本批各任务后 | 差异解释 |
|---|---|---|---|
| framework / model-runtime / retrieval-engine / agent-engine / app | 242 / 299(跳1) / 158 / 168 / 4730(跳1) | 236 / 299(跳1) / 158 / 168 / **4697(跳1)** | framework -7（删 InProcessTaskQueue/RetryDelayOverride 测试）；app -44（删 6 个旧队列替身/Redis 测试类，新增 outbox handler 2 + envelope 1 + ArchUnit/en_US/outbox 事务 5）；JR-4 runtime 视图 +4；P1-1 K6 装配边界 +2 |
| failsafe（真 PG IT） | 41 | **44**（+JobRunrStorageIT 2 + JobOutboxExecutionIT 1；P0-1 跳过） | P0-1 未做；JR-1/2 存储/outbox/E2E 契约新增 3 |
| 守卫 | 62 | 63（P0-4 +1） | `check-map-budget`；README checks 目录 54→55 |
| 前端 | 861 | 861（type-check / check:api / check-i18n / scan-i18n-gaps / build 全绿） | P0 不动前端契约 |

### 14.3 新依赖登记

| 工件 | 版本 | 引入批 | 依赖树证据 | 备注 |
|---|---|---|---|---|
| org.jobrunr:jobrunr-spring-boot-3-starter | **9.0.1** | P1-2 | starter POM 依赖 `spring-boot-starter:3.5.16`（与仓内同版）；app dependency:tree | V3 建表 + `skip-create=true` |
| io.modelcontextprotocol.sdk:mcp-core | 2.2.0（实测存在，**不采纳**） | P1-3 | 源码 spike 见 `2026-12-04-mcp-java-sdk-spike.md` | 逐跳 SSRF / cancelled 不支持 → D26 退回自研；不写入依赖 |
| com.nimbusds:oauth2-oidc-sdk | **不采纳** | P1-3 | M-4 评估：无 JOSE/JWT 验证流程可收编 | 11.39.1 存在但无调用点 |
| io.opentelemetry.proto:opentelemetry-proto | **1.3.2-alpha** | P1-5 | `dependency:tree`：framework 直连；其 POM 声明 protobuf-java 3.23.4，仓内 pin 3.25.5 | 替换自维护 proto；最新 1.7.0-alpha 走 protobuf 4.31，与 3.x 生成链冲突故不选 |
| io.grpc:grpc-api / grpc-netty-shaded | 1.66.0 | P1-5 | 显式依赖树（starter 删除后） | 原由 net.devh starter 传递 1.63.0；现统一 1.66.0 |
| cn.dev33:sa-token-* | 1.46.0 | P1-1（GO 后） | | 拍板门后 |

### 14.4 偏差登记

（执行中发现的与蓝图/本方案偏差，逐条：编号、内容、为何不在本批解决、后续归属。）

| # | 偏差 | 处置 / 后续归属 |
|---|---|---|
| D1 | **P0-1 由用户拍板跳过**（2026-12-04）：检索回归门禁不做；已生成的 corpus/IT/生成器全部删除 | 验收 #7 保留离线 `deploy/search-benchmark`；若后续重启，按本方案 §3 但修正 D2/D3 |
| D2 | P0-1 阈值规则自相矛盾：ru recorded=0.636，方案“其余 ≥0.80”会使 floor(0.80) > recorded、上线即红 | 若重启，floor=recorded−0.05（ru 0.586）；绝对下限仅对 recorded 已高于它的语种生效 |
| D3 | P0-1 种子表应为 `embeddings`（生产关键词索引在 `embeddings.content`），不是方案写的 `chunks`；hybrid 基准是合成向量夹具，不宜门禁 | 若重启按 `embeddings` 播种；hybrid 仅日志记录 |
| D4 | PRE 基线：方案写 framework 241，实测 242；HEAD 已从 `b513bdf96` 前进到 `c663d3504`，PRE 的在途 client-abort 修复已由 `a510e66c6` 提交 | 本方案台账已按实测修正；PRE 不再有提交动作 |
| D5 | P0-2a 候选名 `orEpoch` 名不副实：`orGoZero(null)` 回落的是 `0001-01-01T00:00:00Z` 零值时间哨兵，不是 1970 纪元；`"0"` 才是合法 1970 epoch | 采用 `orZeroTime`；javadoc 明确两者语义 |
| D6 | P0-2a 清单漏了其它 Go 命名助手：`parseGoDurationMs`/`parseGoDuration`/`isGoBlank`/`formatGoFloatF`/`EmbeddingStatusLine.go`，以及指向已不存在 `yuque.GoDuration` 的 javadoc | 已在 `eb3a4f18e` 一并语义化；零逻辑变化 |
| D7 | P0-3 的“删除旧设施”已在 2026-11-28 由 `79173b53c` 完成（`ErrorCode`/`ErrorResponseCodeMapper`/legacy 字段/纯文案工厂全清零） | P0-3 实际范围缩为：expression allowlist + 校对状态 + en_US 等价断言 + 终验；证据见 `proofing-status.md` §6 |
| D8 | P0-2c 四个 path-keyed 基线无法用 `--write` 换锚（守卫把改名读成“新增”，拒绝收紧） | 手工等值移锚后 check 模式全绿；已在提交 `3037c86ae` 说明 |
| D9 | P0-2d 红态探针新增主码类会触发生成文档守卫（module-package-map/domain-index）先行红 | 探针期间用 `compile` + `surefire:test` 绕过守卫验证规则本身；探针删除后正常全绿 |
| D10 | P1-5 OTel 官方 jar 最新 1.7.0-alpha 依赖 protobuf-java 4.31，与仓内 3.25.5 生成链不兼容（docreader protoc 3.25.5） | 选 **1.3.2-alpha**（protobuf 3.x）；OTLP 金样 sha256 切换前后一致。若将来升级 protobuf 4.x，再整体抬 OTel 版本 |
| D11 | P1-5a 不能“裸删 starter”：它传递 grpc-api/netty-shaded 1.63（docreader 手写 ManagedChannel 与测试 NettyServerBuilder 依赖） | 显式补 `grpc-api/grpc-protobuf/grpc-stub/grpc-netty-shaded` 1.66.0；依赖树零 net.devh |
| D12 | **JobRunr OSS 9.0.1 不支持“入队加入 Spring 事务”**（官方列为 Pro；`DefaultSqlStorageProvider` 自取连接并 `conn.commit()`） | 用户拍板 A：V4 `job_outbox` 与业务同事务写入，relay 提交后投递；JR-2 落 relay/handler |
| D13 | JobRunr 迁移锁哨兵 id = 全零 UUID；`installedOn` 必须是**过去**的 `Instant`（未来时间会触发 “migrations timed out”） | V3 的 v000 改非零 UUID、时间改 `2026-12-04T00:00:00Z`；已在 `2bcc2fca9` 修正 |
| D14 | JobRunr 表 id 为 UUID/字符串（官方 schema），不能按业务表 bigint 规约改造 | 新增 **S 类**（运行时系统表，无 tenant_id、不挂 RLS）；`checkIds/checkRls/checkPolicies` 对 S 跳过，57 应用表规则不变；用户确认保持官方方案 |
| D15 | MCP SDK 2.2.0 spike 两项关键不通过：JDK HttpClient 无逐跳 SSRF 钩子；源码无 `notifications/cancelled` 模型/API（且有 Reactor 3.9.0-RC1/Jackson 2.22 传递） | 按 D26 退回自研；M-1/M-2/M-4 继续在自研客户端上做；不引入 mcp-core |
| D16 | JobRunr OSS 无事务入队已由 outbox 补；但 outbox 状态机需要 **pending→dispatched→sent/dead** 才能在“运行中”继续占 TaskID | V5 增 `not_before`/`max_retries`/pending+dispatched 唯一索引；relay 标记 dispatched，handler 成功/终态失败收口 |
| D17 | JobRunr 用单张 `jobrunr_jobs` 表，无 asynq 的多命名队列；`JobStats` 也无 per-queue 拆分与独立 retry/latency 指标 | runtime 概览改为 JobRunr `JobStats` 聚合成单行 `jobrunr`（pending=enqueued+awaiting、archived=failed、completed=succeeded、retry=0、latency/memory=null）；任务页按 JobRunr 状态分页，`retry` 空页；删除/取消/立即执行/清空死信保持 503 |
| D18 | JobRunr dashboard 需要 admin 鉴权/frame-ancestors 适配；JR-4 拍板项默认“成本高则关闭+文档” | `jobrunr.dashboard.enabled=false`；worker 默认开启（`JOBRUNR_WORKER_ENABLED:true`） |
| D19 | JR-3 的 InProcess 替身未下沉 testFixtures：五队列已无进程内实现，H2/单测以 mock 端口覆盖 | 直接删除替身（方案 JR-3 允许“实测可接受则删替身”）；JobRunr 只在真 PG IT/生产装配 |
| D20 | M-4 Nimbus：当前 auth OIDC code exchange/discovery 未实现、MCP OAuth 无 JWT/JWKS 校验，无手写 JOSE 流程可收编 | 不引入 oauth2-oidc-sdk；重评条件见评估文档 |
| D21 | P1-1 Sa-Token：ST-0 后先无 GO；2026-12-05 用户拍板 GO | 在 `v0.12.5` 执行 WP3a/d/e（WP3b/c 已由 W1 收口）；见 `sa-token-migration-2026-11-22.md` §10 |
