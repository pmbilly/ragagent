# 蓝图对照评估与下一步实施建议（2026-12-06）

> **评估对象**：`docs/blueprint/architecture-blueprint.md`（2026-11-09 设计稿，含 §11 2026-12-05 终态对账）
> **代码基线**：分支 `v0.12.7`，HEAD `8ada276ce`，领先 `origin/main` **25 个提交**；工作区另有 **88 个未提交文件**
> **证据口径**：本次为现场实测（`rg` / 迁移文件 / pom / 目录结构 / 守卫脚本），不采信文档自述；测试数以 `HANDOFF.md` 记录的最近一次全量 `mvn -B clean verify`（2026-12-06，app 4752）为准——评估期间存在进行中的构建，`surefire-reports` 为写入中快照，故不作结论。
> **结论速览**：第一阶段（纯重构）已实质收官，蓝图 §7 八条验收中 6 条达成、2 条判据已修订；**第二阶段（C 端新能力）仅完成"身份 + 预算"地基，产品面的四个新域与三个新渠道全部未开工**。当前最大风险不在代码质量，而在**产品闭环缺位**（无内容安全、无留资、无转人工）与**分支/工作区治理**（25 提交未推送 + 88 文件未提交 + 一次未登记的功能裁剪）。

---

## 1. 总评

| 层面 | 结论 | 完成度（估） |
|---|---|---|
| 仓库与模块结构（§5.1/5.2） | ✅ 达成。五模块单向依赖，`contract` 已解散 | ~100% |
| framework（§5.3） | ✅ 主体达成。多租户/多语言/Web/安全/OSS 齐备；Redisson、两级缓存按 ADR 偏离自研 | ~85% |
| 业务域（§5.4） | 🟡 17 域（含新增 customer）；moderation / lead / handoff 三域缺失 | ~70% |
| 域内分层（§5.5） | ✅ 达成。`api/controller/service/repository/mapper/domain/dto/assembler` 齐备，MapStruct 已引入 | ~95% |
| API 与错误（§5.6） | ✅ 主体达成。三组前缀、VO 绑定、i18n 错误码 923 键 × 7 bundle | ~90% |
| 多租户（§5.7） | ✅ 达成。V1~V10 共 63 表启用 RLS、75 条策略，手写租户谓词清零 | ~95% |
| 表结构（§5.7.1） | ✅ 达成。bigint 雪花键、`timestamptz`、单一 V1 基线 + 增量迁移 | ~95% |
| 部署（§5.8） | 🟡 单 jar 成立；api/worker 未拆进程（登记偏离） | ~60% |
| 技术栈（§5.9） | ✅ 达成。Sa-Token 1.46.0 / JobRunr 9.0.1 / MapStruct 1.6.3 / PGroonga / pnpm 全部落地 | ~95% |
| agent-engine（§5.10） | ✅ 保留自研，41 项能力清单在册（compaction 19 类、steer、ParamCaster、JsonRepair 等均在） | ~95% |
| 数据访问（§5.11） | ✅ 主体达成。注解 SQL 清零、跨域走 `api`、Map 棘轮已分类 | ~90% |
| MCP（§5.12） | 🟡 部分达成。cancelled 已补、审批已持久化、fail-open 已删；官方 SDK 与 Nimbus 退回自研（ADR-I/J） | ~65% |
| 验收与安全网（§6/§7） | 🟡 判据已修订；**Playwright e2e 与检索回归门禁均未建** | ~50% |
| 第二阶段清单（§4.3） | 🔴 仅 2/7 项落地（身份、运行时预算） | ~30% |

---

## 2. 逐项完成度

### 2.1 仓库与模块（§5.1 / §5.2）

| 蓝图要求 | 实测 | 结论 |
|---|---|---|
| 五模块 `framework / model-runtime / retrieval-engine / agent-engine / app` | `backend/` 下正是这五个；主码 322,262 行（app 248,070 行 / 2,367 文件） | ✅ 已实现 |
| `contract` 解散，包归位 | 无 `contract` 目录；跨域 `.domain.` 实体 import = 0 | ✅ 已实现 |
| 引擎只暴露 `api` / `spi` | Modulith `allowedDependencies` 显式到 `:: api` 级，ArchUnit 兜底 | ✅ 已实现 |
| 删除守卫脚本 | **未删**：`run-guards.sh` 仍执行 **64 条**（55 个脚本，含红态探针重复执行） | 🟡 判据已由 ADR-A 改写，属登记偏离 |
| `services/docreader` 入仓 + OCR 并入 | `docreader/` 仅剩 `docreader.proto`；prod compose 仍用 `wechatopenai/weknora-docreader:latest` | ❌ 未实现（D9 偏离，已登记） |

### 2.2 framework（§5.3）

| 能力 | 实测 | 结论 |
|---|---|---|
| 多租户插件 + `@IgnoreTenant` + `SET LOCAL` | `TenantLineInnerInterceptor` + 系统通道 | ✅ |
| 多语言 `MessageSource` + `messages*.properties` | `i18n/` 8 个文件；默认 bundle = en-US 手写源 923 键；6 语种各 923 键；`messages_en_US.properties` 为空文件（回落默认） | ✅ 工程完成 |
| Sa-Token 多账号体系 | `sa-token-core/jackson/redis-jackson 1.46.0`，双 `StpLogic`，V6 删 `auth_tokens` | ✅ |
| 统一响应/异常/链路过滤 | `GlobalExceptionHandler` + `StaticErrorRenderer` + `AcceptLanguages` | ✅ |
| Redisson 锁 / 两级缓存 / 失效总线 | 自研 `RedisDistributedLock`；两级缓存**不立项**（ADR-E/F） | 🟡 登记偏离 |
| 字段加解密 TypeHandler | `pid:v1:` AES 密文 + HMAC 查找（V7） | ✅ |

### 2.3 业务域（§5.4）

17 个 `@ApplicationModule` 域：`agentmanagement / agenttools / audit / auth / channel / customer / datasource / favorite / initialization / knowledge / mcp / memory / model / session / storage / vectorstore / websearch`（`config` 为支撑包，不计域）。

| 蓝图域 | 状态 | 说明 |
|---|---|---|
| 基础域 8 个 | ✅ | tenant+system 并入 `auth`，`initialization` 独立（§11.3 已登记） |
| knowledge（含 wiki） | ✅ | wiki 内嵌为 `knowledge.wiki`（登记偏离） |
| channel（IM + embed 合并） | ✅ | 已合并；连接器 `dingtalk/feishu/slack/telegram/wechat/wecom` |
| **customer** | ✅ 已实现 | `passport`/`customer`/`passport_identifiers`/`customer_deletions`/`im_customer_bindings`；平台风控、两级注销、宿主注销端点齐备（V7/V8） |
| **moderation** | ❌ 未实现 | 主码 `moderation` 命中 0；无敏感词表、无输入/输出审核钩子、无云厂商对接 |
| **lead** | ❌ 未实现 | `lead` 相关类 0；无留资表与端点 |
| **handoff** | ❌ 未实现 | 仅一处日志字符串误命中；无转人工接口、无第三方客服对接 |
| channel 新增（公众号/小程序客服/微信客服） | ❌ 未实现 | 渠道码仅 `dingtalk/feishu/lark/slack/telegram/wechat/wecom`；`wechat` 为个人号 iLink（蓝图明确不用于营销） |

### 2.4 域内分层与对象模型（§5.5）

- 包约定：`api/controller(+vo)/service/repository/mapper/domain/dto/assembler` 齐备；`bo` 目录 0 个（蓝图本就"按需"，以 `api` 端口 DTO 承担，合规）。✅
- MapStruct：`mapstruct 1.6.3` 已引入，14 个 `@Mapper` 落地，4 类按特殊形态登记排除（ADR-D）。✅
- 命名：主码 `Ops/Support/Helper/Facade` 后缀 **0**；剩余 8 个 `*TestSupport` 全在 test/fixtures，不计主码。✅
- 事务边界：`AFTER_COMMIT` + `job_outbox` 承载提交后动作。✅

### 2.5 API 与错误（§5.6）

| 要求 | 实测 | 结论 |
|---|---|---|
| 三组 URL 前缀 | `/api/admin/v1`、`/api/v1`、`/api/open/v1`，396 条路由迁移台账全 `done` | ✅ |
| 请求体一律 VO + `@Valid` | `@RequestBody String` = 0；`trimGo`/`GoJsonBindError` = 0 | ✅ |
| 错误码 + i18n 按请求语言渲染 | 923 键 × 7 bundle，字面量首参 0 | ✅ 工程完成 |
| 译文人工校对 | `proofing-status.md`：**工程完成；发布完成未达成**（机器初稿未人工校对） | 🟡 发布门槛未过 |
| 前端类型 100% OpenAPI 生成 | `schema.d.ts` 生成 + `check:api` 逐字对拍 | ✅ |
| SSE 用 `SseEmitter` + 虚拟线程泵 | `session/qa/sse` + `SseFrameWriter` 已按蓝图重构 | ✅ |

### 2.6 多租户与表结构（§5.7 / §5.7.1）

- V1 基线 57 表 / 69 策略；V1~V10 合计 **68 表**、**63 表启用 RLS**、**75 条策略**；`check-tenant-rls-policies` / `check-tenant-scope` / 租户表分类（62 表 A/B/C/D/S）三方对账。✅
- 真 PG IT：failsafe 44/0/0/0，跨租户拒绝矩阵 20 + 租户报告硬门槛 20+9。✅
- 主键 bigint 雪花 + 字符串序列化；时间 `timestamptz`。✅
- 手写 `tenant_id` 谓词清零（`legacyStatements` 199→0）。✅

### 2.7 技术栈（§5.9 / D1~D27）

| 选型 | 终态 | 结论 |
|---|---|---|
| JDK 21 / Boot 3.5.16 / Jackson 2 | pom 一致 | ✅ |
| Spring Modulith 1.4.14 + ArchUnit 1.4.2 | 17 域 `verify()` 零违例 | ✅ |
| Sa-Token 1.46.0（不引 starter） | ADR-M | ✅ |
| JobRunr 9.0.1 + 事务性 outbox | ADR-H；V3~V5 | ✅（dedupe 索引只盖 pending/dispatched，已登记） |
| PGroonga 替换 ParadeDB | 自建镜像；70 例 × 6 语种对拍 recall@10 0.906 vs 0.578 | ✅ |
| 三引擎上线、六引擎停用保留 | `EngineDescriptorCatalog` | ✅ |
| MapStruct / pnpm | ADR-C/D 翻案回归蓝图 | ✅ |
| MCP 官方 SDK | **退回自研**（ADR-I：逐跳 SSRF 与 cancelled 不支持） | 🟡 修订 |
| Nimbus OAuth | **不适用**（ADR-J：无 JOSE 流程可收编） | 🟡 修订 |

### 2.8 agent-engine（§5.10）

41 项能力清单抽查全部在位：`compaction/` 19 个类、`SteerIntake`、`ParamCaster`、`JsonRepair`、`ThinkStreamSplitter`、`TokenEstimator`、`ContextBudget`、`MessageSanitizer`、`ToolBatchExecutor`。模块 168 测试全绿。✅

### 2.9 MCP（§5.12）

| 目标 | 实测 | 结论 |
|---|---|---|
| 协议客户端官方 SDK | 自研（ADR-I） | 🟡 修订 |
| `notifications/cancelled` | `McpProtocol.METHOD_CANCELLED_NOTIFICATION` + `DefaultMcpClient` 已发（20/20） | ✅ |
| 审批持久化 + 事件驱动 | `mcp_tool_approvals` 表（V1）+ 唯一索引 | ✅ |
| 删除 fail-open | 已删（23/23） | ✅ |
| 职责归位（协议→adapter，工具包装→agenttools） | `mcp/adapter`、`mcp/protocol`、`agenttools` 分层 | ✅ |
| list_changed / 进度 / 结构化输出 | 明确不做（自研缺口登记） | 🟡 登记 |

### 2.10 验收与安全网（§7）

| # | 条款 | 状态 |
|---|---|---|
| 1 | 无 contract；无 Ops/Support/Helper/Facade | ✅ |
| 2 | 无 rawBody / Go 工具 | ✅ |
| 3 | 无手写租户条件；RLS 全覆盖；跨租户拒绝测试 | ✅ |
| 4 | 错误码 + i18n 覆盖同语种 | ✅ 工程完成（校对未完成） |
| 5 | 前端类型全生成 | ✅ |
| 6 | 架构规则全 Java 测试表达，`check-*.py` 清零 | 🟡 判据修订（ADR-A）：结构归 Modulith/ArchUnit，64 守卫只管契约卫生 |
| 7 | 检索回归不劣于基线 | 🟡 判据修订（ADR-B）：门禁未固化，仅离线 benchmark 留存 |
| 8 | 旧系统录制 e2e 全通过 | 🟡 判据修订（ADR-B）：改为 API 冒烟 + 真 PG IT |

### 2.11 第二阶段清单（§4.3）

| # | 条目 | 状态 |
|---|---|---|
| 1 | customer / moderation / lead / handoff + 渠道新增 | 🟡 仅 customer 完成（moderation/lead/handoff 0 代码） |
| 2 | 开场问题/欢迎语多语言 + 一键翻译 | ❌ 未实现（`starters.items` 仍是 `strList` 单语言） |
| 3 | KB 主语言 → ES/Milvus 分析器 | ❌ 未实现（`primaryLanguage` 命中 0） |
| 4 | 访客限流 / Token 预算 / FAQ 免调模型 | 🟡 前两项已完成（V9/V10 + 平台风控页）；**FAQ 免调大模型未实现**（只有排序优先级与展示阈值，主链仍调模型） |
| 5 | 单租户部署开关 | ❌ 未实现（命中 0） |
| 6 | 挂件手机端优先改版 | 🟡 有基础自适应（`min(320px,86vw)`、6 个文件含 `@media`），未做手机端优先重构 |
| 7 | 语言取值加"客户偏好" | ❌ 未实现（`preferredLanguage` 命中 0） |

---

## 3. 主要差距（按严重度）

**A. 产品闭环缺位（最高）**
1. **无内容安全（moderation）**：C 端面向外部访客，输入/输出无审核、无敏感词与广告法极限词表。这是合规硬门槛，且后补要改 QA 主链两处（输入前置、输出后置）与 SSE 事件。
2. **无留资（lead）**：营销定位下"推荐→留资"断链，客户域有 `customer` 但无联系方式意向沉淀。
3. **无转人工（handoff）**：D13 依赖渠道原生接待，但接口与"对话记录+摘要"打包能力均不存在，公众号/小程序客服接入也无处落地。
4. **渠道覆盖与定位不匹配**：现有 7 个渠道全是办公 IM（钉钉/飞书/Slack/Telegram/企微/微信个人号），缺 C 端主战场（公众号、小程序客服、微信客服）。

**B. 运营面缺位**
5. 开场问题/欢迎语单语言（D3 偏离未收敛），多国租户无法本地化首屏。
6. 语言取值无"客户偏好"一级，只能靠 `Accept-Language`。
7. KB 主语言属性缺失 → ES/Milvus 客户的多语言召回仍靠通用 bigram 兜底。

**C. 工程与供应链**
8. **docreader 未入仓、prod 镜像钉 `latest`**：解析质量与升级不可控，离线/私有部署不可交付。
9. **ES/Milvus 不受 RLS 保护**：隔离只靠 KB 归属校验，属已知弱环节。
10. **i18n 译文未人工校对**：错误文案按机翻上线，7 语种质量不可控。
11. api/worker 未拆进程：worker 与 api 同 jar，无法独立扩缩容。
12. 安全网缺失：Playwright e2e 不建、检索回归门禁不固化，二阶段改版无回归网。

**D. 已登记的小额技术债**
13. `Hs256Jws.verify` 对缺失 `exp`/`nbf` 放行（唯一消费方自补）。
14. outbox `dedupe_key` 部分唯一索引只盖 `pending`/`dispatched`。
15. runtime 任务操作端点恒 503、`allowed_actions` 恒空。
16. Spring Boot 3.5 / Jackson 2 已无开源补丁，需自行跟踪 CVE。

---

## 4. 风险点

| 风险 | 证据 | 影响 | 处置建议 |
|---|---|---|---|
| **分支漂移** | 领先 `origin/main` 25 提交，全部未推送 | 与上游/协作方冲突成本随时间上升 | 本批收口后立即推送，或明确"私有分支"策略 |
| **工作区脏且含功能裁剪** | 88 个未提交文件；删除 mattermost/qqbot/yunzhijia 三个适配器约 2,900 行 + 前端图标 + 金片 | 未登记的渠道范围收缩；与 `channel` 域文档/README 不一致；误提交风险 | 拆成独立提交（`refactor(channel): 下线三渠道`），同步更新渠道清单与文档 |
| **合规缺口** | moderation 0 代码 | C 端上线即违规风险（内容安全、广告法） | 列为二阶段 P0 |
| **供应链** | docreader `:latest` | 上游 breaking 直接打穿解析链路 | 镜像 digest 钉版本，再谈 fork |
| **多租户弱环** | ES/Milvus 无 RLS | 归属校验漏一处即跨租户泄露 | 归属校验单点化 + 集成测试覆盖 |
| **验收判据漂移** | #6/#7/#8 三条已由 ADR 改写 | 新读者按原文核对会认为"未达成" | 蓝图 §7 内嵌修订标注（已部分完成），评估口径统一到 §11 |
| **账实不符** | 蓝图 §11 写 17 域/919 键/69 策略；实测 17 域（含 customer）/923 键/75 策略 | 后续评估基于旧数 | 更新 §11 读数并注明日期 |

---

## 5. 下一步实施建议（按优先级与先后顺序）

排序原则：**合规 → 变现闭环 → 渠道承载 → 体验与多语言 → 工程债**。每批可独立验收、独立回滚。

### P0 收口批（立即，1~2 天）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P0-1 | 收口 88 个未提交文件：渠道三适配器下线单独成提交，system settings 改动单独成提交，同步 README/`docs/architecture` 渠道清单 | 2~3 个语义提交，工作区干净 | `mvn -B clean verify` 全绿 + 64 守卫 + 前端 864 |
| P0-2 | 推送 25 个提交（需用户明确授权） | 远端与本地一致 | `git status` 无 ahead |
| P0-3 | 回填蓝图 §11 读数（17 域含 customer、923 键、75 策略、64 守卫）并标注日期 | §11 与实测一致 | 抽 5 项数字可复现 |
| P0-4 | 检索回归门禁决策：固化 `deploy/search-benchmark` 为 `-Pit` 可跑门禁，或正式登记"不固化" | 二选一落文档 + 脚本（若固化） | 门禁可重复跑出同一 recall |

### P1 合规批：moderation 域（3~5 天）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P1-1 | 新建 `moderation` 域骨架（`api/controller/service/repository/domain/mapper/dto` + `package-info` + Modulith `allowedDependencies`） | 域可编译、`verify()` 零违例 | 域矩阵测试更新 |
| P1-2 | 审核接口抽象 `ModerationPort` + 本地敏感词/极限词表（PG 表 + 缓存） | `moderation.api.ModeratePort` + 词表迁移 V11 | 单测覆盖命中/未命中/降级 |
| P1-3 | 接入 QA 主链：输入前置拦截、输出后置拦截、拒答文案走 i18n | `session/qa` 两处钩子 + 新错误码 | 命中即拒答且 SSE 事件序列不变 |
| P1-4 | 管理面词表 CRUD 与控制台页面（租户级） | `/api/admin/v1/moderation/**` + console 页面 | 契约测试 + 前端类型生成 |

### P2 变现批：lead + handoff（5~8 天，依赖 P1）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P2-1 | `lead` 域：留资表（关联 `customer`）、提交端点、来源与意向字段 | V11/V12 迁移 + `/api/v1/leads` + 控制台列表 | 跨租户隔离 IT |
| P2-2 | 挂件侧留资卡片与提交链路（多语言文案） | widget 组件 + 事件埋点 | e2e 冒烟（API 级） |
| P2-3 | `handoff` 域：转人工请求接口 + 对话记录与 Agent 摘要打包 | `handoff.api` + 摘要生成（复用 compaction 摘要） | 摘要不含敏感字段 |
| P2-4 | 首个第三方客服对接（待拍板：七鱼/智齿）+ 渠道原生接待占位 | 一个 Adapter + 配置项 | 沙箱联调通过 |

### P3 渠道批：C 端主战场（5~8 天，与 P2 并行可行）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P3-1 | 公众号渠道（服务号消息 + 客服消息） | `channel/connector/officialaccount` | 回调验签 + 金片 |
| P3-2 | 小程序客服消息渠道 | `channel/connector/miniprogram` | 同上 |
| P3-3 | 微信客服（wecom kf）渠道，与 handoff 打通 | `channel/connector/wecomkf` | 转人工走原生接待 |
| P3-4 | 渠道清单/控制台下拉/文档同步 | 渠道枚举 + console 选项 + 文档 | 契约测试 + `check:api` |

### P4 体验与多语言批（4~6 天）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P4-1 | 开场问题/欢迎语多语言结构 `{default, zh-CN…}` + 一键翻译（保存时调一次 LLM 出草稿） | `AgentConfigJson` 结构升级 + 迁移脚本 + 管理端编辑器 | 旧单语言数据自动包成 `{default}`；缺失回落 |
| P4-2 | 语言取值顺序加"客户偏好"一级 | `AcceptLanguages` + `customer.preferredLanguage` | 三档优先级测试 |
| P4-3 | 挂件手机端优先改版（全屏 H5 + 安全区 + 键盘顶起） | widget 布局重构 | 375/414 宽视口快照 |
| P4-4 | 单租户部署开关（关闭租户创建/切换入口） | 配置项 + 前端隐藏 | 开关两态测试 |

### P5 工程债批（可穿插，2~4 天）

| # | 任务 | 预期产出 | 验收 |
|---|---|---|---|
| P5-1 | docreader 入仓 `services/docreader` + 镜像 digest 钉版本 + OCR 并入 | 目录 + Dockerfile + compose 改引用 | 解析回归样本对比 |
| P5-2 | i18n 译文人工校对（默认 en + zh-CN 先行） | `proofing-status.md` 转"发布完成" | 抽检 100 键 |
| P5-3 | ES/Milvus 隔离补强：归属校验单点化 + 跨租户用例 | 一处校验入口 + 2 条 IT | 越权读取被拒 |
| P5-4 | KB 主语言属性 → ES 分析器 / Milvus BM25 分词 / 查询端分词 | V12 迁移 + `spi` 扩展 | 三引擎多语言召回对比 |
| P5-5 | 小债清理：`Hs256Jws` exp 必填、outbox dedupe 索引、runtime 任务端点 | 3 个修复 | 对应测试 |

### 建议的批次顺序

```
P0 收口（1~2d）
   └─► P1 moderation（3~5d）──┬─► P2 lead + handoff（5~8d）
                              └─► P3 渠道（5~8d，可与 P2 并行）
                                        └─► P4 体验与多语言（4~6d）
                                                  └─► P5 工程债（穿插）
```

**顺序理由**：P0 不先做，后续每批都叠在 88 个脏文件与 25 个未推送提交上，回归成本翻倍；moderation 先于 lead/handoff，是因为它改的是 QA 主链两处入口，越晚改越贵，且是 C 端上线的前置合规条件；渠道与 handoff 强耦合（转人工依赖渠道原生接待），放在同一条线上；多语言运营面不阻塞主链路，可后置；docreader 与 ES/Milvus 属供应链与隔离，不阻塞功能交付。

---

## 6. 需拍板的决策

| # | 决策 | 选项 |
|---|---|---|
| 1 | 25 个提交是否推送 | 立即推 / 明确私有分支策略 |
| 2 | 渠道三适配器下线是否成批 | 保留（恢复代码）/ 正式下线并登记（倾向） |
| 3 | 首发 C 端渠道 | 公众号 / 小程序客服 / 微信客服（影响 P3 顺序） |
| 4 | 第三方客服对接对象 | 七鱼 / 智齿 / 暂缓 |
| 5 | 检索回归门禁 | 固化 / 正式登记不固化 |
| 6 | docreader 是否本季度入仓 | 入仓 / 继续用上游镜像（需钉 digest） |
