# 第一阶段关账（蓝图终态对账）+ P3 卫生批 实施方案

> **文档状态**：待执行
> **编制日期**：2026-12-05
> **执行对象**：接收本方案的独立实施 Agent
> **工作目录**：`/Users/billy/ragagent`
> **上游依据**：`blueprint-gap-assessment-and-next-optimization-2026-12-04.md`（评估）＋ 用户 2026-12-05 指示「先做一+二（除 D9 半截）」
> **实施顺序**：P0 基线 → DOC-1 → P3-1 → P3-2 → P3-3 → P3-4 → P3-5 → P3-6 → P3-7 → P3-8 → P3-9 → P3-10 → P3-11（pnpm 翻案）→ P3-12（MapStruct 翻案）→ 终验
> **预估体量**：DOC-1 约 0.5 天；P3-1~10 约 1.5~2 天；P3-11 约 1 天；P3-12 约 1.5~2 天——全批约 4.5~5.5 天
> **2026-12-05 用户拍板追加**：pnpm 翻案（P3-11）与 MapStruct 全量翻案（P3-12）；Redisson/Nimbus 维持偏离登记（ADR-E/ADR-J，ADR-J 补 P2 重评路径）
> **提交纪律**：逐任务提交；**推送必须等待用户明确确认**；金片/OpenAPI 任何变化先停、逐文件审查 diff

---

## 0. 执行说明

### 0.1 全程硬约束

1. 命令从仓库根执行，先 `export JAVA_HOME=$(brew --prefix openjdk@21) && export PATH="$JAVA_HOME/bin:$PATH"`；管道/后台命令用 `PIPESTATUS`（zsh 下用 `$pipestatus[1]` 或 `cmd; echo $?`）验证退出码，防假绿。
2. **分支**：从当前 HEAD（`b3cf132a1`，main 与 v0.12.5 已同步）新建 `v0.12.6`，延续版本分支惯例。
3. **对外契约默认零变化**。三个例外已显式授权并各配纪律：P3-6（修复 bug 导致的载荷值变化）、P3-7/P3-8（新增可选响应字段）。涉及金片/OpenAPI 的步骤一律：先 `contract.refresh=false` 跑相关测试收集真实差异 → 逐文件人工审查 diff → 定向重录 → `npm run check:api` 前端类型 regen。**禁止全量盲刷。**
4. 数据库红线：**V1 checksum 不可改**；本批**预期零新增迁移**（不触碰 migrations/versioned 的内容；D-06 只动构建期目录装配）。
5. **本批不新增常驻守卫**（守卫计数保持 64，避免 8 处文档计数联动；P3-9 的对账用一次性扫描清零 + 提交说明记录，不建 check 脚本）。若执行中发现必须新增，停下上报。
6. Modulith 约束：`BusinessApplicationModulesVerifyTest` 无过滤 `verify()` 全程绿；不刷新任何基线来"制造"通过。
7. **明确排除项（勿顺手做）**：
   - **D9 半截（prod docreader 镜像钉版本/fork）——用户明确排除**；`deploy/docker-compose.prod.yml` 的 `wechatopenai/weknora-docreader:latest` 一行都不动；
   - e2e / Playwright（用户 2026-12-04 拍板暂不做）；检索回归门禁固化（P0-1 已拍板跳过，保留离线 benchmark）；
   - ES/Milvus KB 主语言分析器（缓做）；JobRunr dashboard/任务操作 503 端点（维持 HANDOFF §11.1 #25 登记）。
8. 删类/搬包/改名后：`package-info` 计数与四个 gen 脚本（`gen-arch-index`/`gen-module-map`/`gen-domain-index`/`gen-pipeline-map`）同步重跑；新文件 EOF 换行。
9. **既有踩坑速查**：`-pl backend/app` 定向/IT 前必须先 install 上游（m2 旧快照会让新方法"不存在"假红，上一批 `markDead` 刚踩）；`mvn clean verify` 若 P3-1 修好则不再需要手工恢复 `build/generated-migrations`（以 P3-1 完成为界）；ci-smoke 专用口 18083 可能有残留进程（`lsof` 查杀）。
10. 对用户既存改动的纪律：工作区若出现本方案清单之外的未提交改动，逐文件确认归属，不覆盖不还原，无法安全隔离即停止。

### 0.2 红灯处理原则

本任务新增问题本任务内修；既有问题登记并停，不顺手修；环境缺失（Docker/PG）明确标"未执行"；测试数减少、跳过增加、架构测试空转（发现 0 类）一律按失败处理。

### 0.3 编制期取证摘要（2026-12-05，执行者可直接引用）

| # | 事实 | 证据 |
|---|---|---|
| F-1 | D-06 根因已定位：`backend/app/pom.xml:358-376` 的 `maven-clean-plugin` 执行 `prune-generated-migrations` 绑 **`initialize`**（清空 `build/generated-migrations`）；`:379-397` 的 `sync-migrations`（resources:copy-resources）绑 **`process-resources`** 回填。根 `pom.xml:319-345` javadoc 执行绑 `verify`，javadoc mojo 会 fork 项目生命周期**至 `generate-sources` 为止**（含 `initialize`，不含 `process-resources`）⇒ fork 里 prune 重跑、sync 不重跑，构建结束后目录被删 | pom 行号如左 |
| F-2 | `build/generated-migrations` 的消费方 7 处：`Dockerfile`、`AGENTS.md`、`deploy/build-images.sh`、`deploy/Dockerfile.app`、`scripts/dev/java-server-up.sh`、`scripts/checks/check-insert-id.py`、`docs/internal/HANDOFF.md` | rg 清单 |
| F-3 | D-05 现状：`scripts/baselines/package-cycles.baseline.json`（R9 包级 SCC 棘轮）；Modulith 批（2026-12-04）台账记录基线 **4 组**；脚本 `scripts/checks/check-package-cycles.py` | BM 台账 D-05 |
| F-4 | D-09 现状：`check-domain-contracts.py --list` 实测 **40 条域间边 / 基线仅 6 条**（39 level-ok + 1 intra-family `session→agenttools` 10 类；clearable/owner 均 0；跨域实体 import 0）；BM-3 台账另记"4 处陈旧类可收紧"；当时未整份 `--write`（340 行重写会掩盖审查） | 今日实测输出 |
| F-5 | AgentEngine 558 行（`backend/agent-engine/.../react/AgentEngine.java`，agent-engine 测试 168 条）；ES `ElasticsearchV8RetrieveRepository.java` 482 行（同包 `IndexWriter` 319 / `SearchClient` 157；retrieval-engine 测试 158 条） | wc -l |
| F-6 | chunks/by-id 404 根因在案（2026-12-03 记忆，未修）：agent 消息的引用载荷用的是 **knowledgeId**，而挂件端点 `GET /api/v1/embed/{channelId}/chunks/{chunkId}` 语义是 **chunkId**，且 refs 基本为空 ⇒ 点击引用 404 | 记忆 + `EmbedChannelPublicController` |
| F-7 | `/platform→/console` 已有评估结论（2026-11-30 记忆）：纯前端改动 ~30 文件/100 行，后端/nginx/API 零改动；三收尾点=catch-all 重定向 / Lite sessionStorage 旧值 / 散落硬编码对账 | 记忆 |
| F-8 | wrapperFiles 基线：`scripts/baselines/tenant-sql-exceptions.json:57` 的 `wrapperFiles` 块，注释明示"按域复核后逐步收紧"（v0.12.2 遗留登记） | 基线文件 |
| F-9 | 审计展示名：2026-11-25 缓做理由是"租户级审计无消费 UI"——执行时先核实 console 是否已有审计列表页（`AuditLogController`/`AuditLogListRespVo` 后端在），有 UI 才做，无则登记不动 | 记忆 |
| F-10 | avatar：customer 表存了 SSO picture claim 解析出的头像但无任何消费面（同"只存不用"族） | 记忆（customer-quota 批） |
| F-11 | 闸门基线（2026-12-05 修复批终验）：`mvn -B clean verify` app 4707/0/0/1 · framework 236 · model-runtime 299(跳1) · retrieval 158 · agent 168 · **64 守卫**；PG IT failsafe 44/0/0/0 + 门槛 20+9；前端 861 + check:api + build；冒烟绿 | 本日实测 |
| F-12 | 蓝图内嵌标注是既有惯例：正文已有「2026-12-04 已完成：Task 13」（§5.7.8）、「2026-12-03 ADR 偏离」（§5.11.4）等 dated 标注——本批 DOC-1 沿用该模式，属 sanctioned practice 而非"改历史快照迁就代码" | 蓝图原文 |
| F-13 | pnpm 迁移触点实测：`frontend/Dockerfile`（:44/:46 `npm ci`、:53 build、:37 `file:vendor/xlsx-*.tgz` 本地 tgz 依赖须先拷贝）、`deploy/build-images.sh:53/55`、`.github/workflows/ci.yml:122-128` 四命令、`patch-package` postinstall + 唯一补丁 `patches/tdesign-vue-next+1.19.2.patch`、根 scripts 9 处 `-w @ragagent/*` 工作区调用 | rg/ls 实测 |
| F-14 | MapStruct 迁移面实测：12 个 assembler 目录、30 个手写类、合计 1,845 行（knowledge 6 类最大，其余每域 2~3 类） | find/wc 实测 |

---

## 1. 基线冻结（P0，先做，约 15 分钟）

1. `git status --short` 确认工作区干净（当前 HEAD `b3cf132a1`）；建分支 `v0.12.6`。
2. `mvn -B clean verify`（约 9 分钟）+ `bash scripts/run-guards.sh` 记录基线读数，与 §0.3 F-11 对账；差异即停。
3. 前端四项抽查一项（`npm run type-check`，P3-11 前仍为 npm 口径）确认环境。
4. 本方案文档自身随 DOC-1 的提交一起入库（见下）。

---

## 2. DOC-1 蓝图第一阶段终态对账（约 0.5 天，纯文档）

**对象**：`docs/blueprint/architecture-blueprint.md`（537 行）。
**目标**：让蓝图成为二阶段开发的"当代权威"，而不是一份每轮都会被新 Agent 重新质疑的欠账清单。
**非目标**：不重写正文叙述（快照原则）；不改动 §5 各节的技术方案描述；不做第二阶段规划（§11.4 只放接手面指针）。

### 2.1 正文最小内嵌标注（只加 4 处）

1. 头部「状态：待审批」行追加 dated 标注：`**状态：待审批 → 第一阶段已执行完毕，终态对账见 §11（2026-12-05）**`。
2. `# 7. 验收标准` 标题下加一行：`> **终态对账（2026-12-05）**：八条逐条结论与证据见 §11.1；其中 #6、#8 判据经用户拍板修订，见 §11.2 ADR-A/ADR-B。`
3. `# 4.2 其他已定决策` 表格后加一行注记：`> D1~D27 的执行终态与偏差裁决见 §11.2（2026-12-05）。`
4. `## 5.4 app 的业务域` 表格后加一行：`> 域模型终态为 17 域，与上表的三处差异（knowledge.wiki 内嵌 / tenant+system 并入 auth / initialization 独立）终裁见 §11.3。`

### 2.2 追加 `# 11. 第一阶段执行终态（2026-12-05）`（新增章，核心交付）

**11.1 验收对账表**——§7 八条逐条，每行：终态（达成/达成带登记/判据修订）+ 关键证据（提交 SHA 或读数）。数据：

| # | 终态 | 证据要点（执行者据此扩写） |
|---|---|---|
| 1 | 达成 | contract 已解散；主码 Ops/Support/Helper/Facade **0**（8+14 改名 `8429e5b86`/`3037c86ae`；ArchUnit 禁令无白名单 `92fe963bf`） |
| 2 | 达成 | rawBody/trimGo/GoJsonBindError 0；`orGoZero→orZeroTime`（`2b56e3d71`）+ 同族 Go 助手清理（`eb3a4f18e`） |
| 3 | 达成 | 手写租户谓词清零（`fab7ab0d9` 批，legacy 199→0）；V1 57 表 RLS ENABLE+FORCE + 69 策略；跨租户拒绝 PG IT 20+9 持续在门 |
| 4 | 达成（双态登记） | 十位业务码 + 919 键 × 7 语种 + en-US 默认手写源；**工程完成 ≠ 发布完成**（机器初稿未人工校对，`proofing-status.md` 口径） |
| 5 | 达成 | `packages/api-client/src/schema.d.ts` 由 OpenAPI 快照生成 + `check:api` 逐字对拍 + 46 动态登记守卫 |
| 6 | **判据修订（ADR-A）** | 见 §11.2 |
| 7 | **判据修订（ADR-B 附带）** | P0-1 用户拍板跳过（2026-12-04）；质量证据留存：`deploy/search-benchmark` 70 例 × 6 语种对拍，pgroonga-bigram keyword recall@10 = 0.906 vs paradedb-current 0.578，泰语 0→0.67 |
| 8 | **判据修订（ADR-B）** | 见 §11.2 |

**11.2 设计决策终态与 ADR 追记**——D1~D27 一张终态表（每行：决策点 / 蓝图原选 / 落地终态 / 证据指针）。其中需要**新写 ADR 段**的（其余只写一行终态+指针）：

- **ADR-A（修订验收 #6）**：结构边界由 Spring Modulith 1.4.14 `verify()`（17 域零违例、无 OPEN、无 `:: *`、无违例基线）+ ArchUnit 1.4.2 承接；64 条 Python 守卫只管契约/文档/文本卫生/棘轮，每条有红态探针。判据从「check-*.py 清零」改为「结构规则零 Python 化；其余守卫允许脚本形态」。
- **ADR-B（修订验收 #8）**：Playwright 界面 e2e 不建（用户拍板 2026-12-04）。一阶段验收判据改为：API 冒烟（ci-smoke）+ 真 PG IT（failsafe 44 + 租户报告硬门槛 20+9）+ 检索离线基准记录。修订理由：录制对象（旧系统）已不存在，原文判据失效；用户已裁决。
- **ADR-C：pnpm 翻案，回归蓝图选型**（2026-12-05 用户拍板）：5.9 原选 pnpm；FS-S0 落 npm workspaces 属无正式裁决的漂移。本批 P3-11 迁回 pnpm（锁文件/补丁机制/CI/Dockerfile 同步），完成后偏离清零，本 ADR 退化为回归记录并回填执行 SHA。
- **ADR-D：MapStruct 全量翻案，回归蓝图选型**（2026-12-05 用户拍板）：5.9/D14 原选 MapStruct（与 furnace 一致）。本批 P3-12 把 12 目录 30 类 1,845 行手写装配全量迁 `@Mapper`；验收红线=VO 不变⇒金片/OpenAPI 零漂移。完成后偏离清零并回填执行 SHA。
- **ADR-E：自研分布式锁代 Redisson**（引用 `docs/internal/plans/p1-lock-cache-events-decisions-2026-12-04.md` ADR-LK-0，重评条件在案）。
- **ADR-F：两级缓存不立项**（同文件 ADR-CA-0）。
- **ADR-G：Modulith events 不引入**（同文件 ADR-EV-0；任务型提交后动作已由事务性 outbox 覆盖）。
- **ADR-H：JobRunr OSS 落地形态为事务性 outbox**（D19 修订：OSS 的 SQL Storage 不加入 Spring 事务〔Pro 功能〕，经用户拍板改为 `job_outbox` 同事务写行 + relay 投递；V3~V5）。
- **ADR-I：MCP 官方 SDK 退回自研**（D26 终态；spike 证据：逐跳 SSRF 与 `notifications/cancelled` 不支持，`docs/optimization/spikes/2026-12-04-mcp-java-sdk-spike.md`；cancelled 已在自研客户端补齐 20/20）。
- **ADR-J：Nimbus 暂不适用**（D27 终态；OIDC code exchange/discovery 未实现、MCP 无 JWT 校验，当前无可替换的 JOSE 流程；会话 JWS 为 framework 自研 `Hs256Jws`，jjwt 已全删）。**重评路径（2026-12-05 补）**：P2 实现后台 OIDC 登录（code exchange/discovery）时按 D27 直接采用 Nimbus——届时本 ADR 收敛为「前置功能补齐后回归蓝图选型」。
- **ADR-K：可观测栈**（§5.9 修订：自维护 otlp-proto 已换官方 `opentelemetry-proto:1.3.2-alpha` jar（1.7 走 protobuf 4.x 不兼容）；维持 Langfuse 装饰器 + Micrometer，不引入全套 OTel SDK）。
- **ADR-L：gRPC 去 starter**（net.devh 移除，显式 grpc 1.66.0 四件套直用，`DocReaderClient` 单 channel）。
- **ADR-M：Sa-Token 落地形态**（D20 终态：双 StpLogic `web`/`web-refresh`、不引 starter、`sa-token-redis-required` fail-fast 护栏、V6 删 auth_tokens；后续 `sa-token-migration-2026-11-22.md` §10）。

**11.3 偏离与重评条件汇总表**——从各处收口到一张表（每行：偏离 / 现状证据 / 重评触发）。至少含：17 域 vs 蓝图 5.4 清单（D-01~D-03 终裁）、dedupe 唯一索引只盖 pending/dispatched（HANDOFF §11.1 #23）、Hs256Jws exp 缺省语义（#24）、runtime 503 端点（#25）、ES/Milvus 无 RLS（蓝图 §10.1 维持）、e2e/P0-1 两个拍板。

**11.4 第二阶段接手面**——一段指针：`blueprint-gap-assessment-and-next-optimization-2026-12-04.md` §8-P2 + HANDOFF 顶部状态；不展开。

### 2.3 纪律与验收

- 全部断链自检：新章引用的每个文件路径/提交 SHA 用 `git cat-file -e` / `test -f` 核实存在；跑 `check-doc-truth`、`check-reference-truth`、`check-go-anchors`（禁「波 N」黑话）、`check-known-gaps`。
- **数字纪律**：写"64 守卫/4707 app 测试"等当前值时，同段落必须带日期（快照口径），防 doc-truth 漂移复发。
- 提交点（含本方案文档一起入库）：

```text
docs(blueprint): 第一阶段终态对账与设计决策 ADR 追记
```

- 停止条件：写 §11.2 时发现某决策的落地事实与既有台账冲突 → 停下核实，不得按记忆写。

---

## 3. P3-1 D-06 构建修复：prune 改绑 `generate-resources`（0.5 天内，先做——后续所有闸门受益）

**根因**（§0.3 F-1）：javadoc mojo 在 `verify` fork 项目生命周期**至 generate-sources**，重跑 `initialize` 的 prune（删目录）但不重跑 `process-resources` 的 sync（回填）。

### 3.1 步骤

1. **先复现**：`mvn -B clean verify` 结束后 `ls build/generated-migrations` —— 期望为空/缺失（红态基线）；顺带验证一个隐患：紧接着裸跑 `bash scripts/run-guards.sh`，观察 `check-insert-id.py` 对缺失目录是红还是静默跳过（**静默跳过 = 守卫盲区，额外登记**）。
2. **修法（默认）**：`backend/app/pom.xml` 把 `prune-generated-migrations` 执行的 `<phase>initialize</phase>` 改为 **`generate-resources`**（默认生命周期 `generate-resources` 紧邻 `process-resources` 之前；javadoc fork 只到 `generate-sources`，不会重跑它；正常构建里 prune→sync 语义不变）。
3. **验证矩阵**（全部实跑）：
   - `mvn -B clean verify` 结束 → `ls build/generated-migrations` **必须含 V1~V6**；
   - verify 一结束（不做任何 mkdir/cp）直接 `bash scripts/dev/ci-smoke.sh` → 必须绿（真实 jar 的 Flyway 走该目录）；
   - verify 一结束直接 `bash scripts/run-guards.sh` → 64 绿（`check-insert-id` 路径完整）；
   - 再跑一次完整 `mvn -B clean verify` 确认 javadoc fork 场景下目录仍在（fork 发生在 verify 期，被复删即说明机制判断错，转备选）。
4. **备选（仅当默认法不成立）**：删除 prune 执行，把 sync 改为"先 rm 后拷"的原子动作（exec-maven-plugin 一条 `rm -rf` + copy-resources，绑 process-resources；仓库仅 mac/linux 构建，无 Windows 面）。同等验证矩阵。
5. **收尾**：`AGENTS.md` 删除"跑独立冒烟前先 mkdir+cp"的 workaround 段（保留命令历史无需）；`docs/internal/HANDOFF.md` 的同款 workaround 口径同步删；`docs/24-测试体系与质量门禁.md` 若有同款描述一并清理（rg `generated-migrations` 逐处过，**只删 workaround 叙事，不动 Dockerfile/build-images.sh/java-server-up.sh 的正常消费**）。

### 3.2 提交点

```text
build(app): 迁移目录清理改绑 generate-resources，修复 javadoc 分叉后目录被删
```

停止条件：改绑后 verify 仍删目录且备选法也无法同时满足四个验证点 → 还原改动，按既有 D-06 登记口径停批上报（此时 §3 收尾的文档清理不做）。

---

## 4. P3-2 D-05 包级 SCC 基线复核与收紧

**对象**：`scripts/baselines/package-cycles.baseline.json`（当前 4 组）+ `check-package-cycles.py` R9。

1. 读基线 JSON 列出 4 组的成员包与边；`check-package-cycles.py --list`（或脚本既有诊断口）取完整 import 边证据。
2. 逐组判定：**可解**（共享类型应下沉 api 包 / 依赖方向可反转 / 下级声明的端口未落位）→ 按最小改动解环；**域内聚合语义**（如 knowledge.wiki ingest 内部状态机协作）→ 基线保留并补一行 justification 注记。
3. 解环的硬约束：纯等价重构；不动公开面（Modulith verify 必须绿）；涉及业务语义重做即停。
4. 每解一组 `--write` 收紧一次，红态探针：临时加一条 import 使某组复活 → 守卫红 → 还原。
5. 终态登记：解了几组、剩几组及理由，写入本批台账与 HANDOFF D-05 条目。

```text
refactor(arch): 包级 SCC 复核——解环 X 组 / 登记 Y 组
```

## 5. P3-3 D-09 域间契约基线对账（6 → 40）

**对象**：`scripts/baselines/domain-contracts.baseline.json` + `check-domain-contracts.py`。

1. `--list` 取当前 40 边全量；与基线 6 条逐边 diff，产出增补清单（34 条）。
2. **人工逐边审查后** `--write` 重写基线（BM-3 当年不写是怕 340 行一次性掩盖审查——本批就是来做这次审查的）：每条新增边核对源类→目标类/目标包，确认落 `api`/`dto`（即 level-ok 档）或需登记例外。
3. **"4 处陈旧类可收紧"**（BM-3 遗留）：在 40 边中定位——判据：边的目标类已不存在 / 源类已无该 import / 引用可收窄到更小公开面。逐处收紧（改代码或删边），收紧后 `--write`。
4. 红态探针：临时在两个无关节点间造一条 import → strict 模式红 → 还原；基线回滚保险：改前备份 JSON 内容进提交 diff 本身。
5. 终态：基线 40 边、每边带档位注记；后续新增边必须登记（棘轮只增审查、默认拒新）——该语义在脚本既有 strict 档已表达，不新增守卫。

```text
refactor(arch): 域间契约基线对账 6→40 并收紧陈旧边
```

## 6. P3-4 AgentEngine 558 行点检（点检优先，拆分有条件）

**性质**：这是三引擎收敛批登记的"真实点检"，**不是预设结论的拆分任务**。

1. 通读 `backend/agent-engine/src/main/java/com/ragagent/agentengine/react/AgentEngine.java`（558 行），按内容聚类输出一张构成表：生命周期编排（start/stop/状态字段）/ 阶段装配 / 事件发射 / 杂项各占多少行、互相耦合点。
2. **拆分判据（三条全满足才拆）**：存在 ≥150 行的内聚类（字段+方法成簇）；拆出后主类降到 ≤300 行量级；拆出件是纯搬移（蓝图 5.10.1 的 41 项能力清单一项不动，agent-engine 168 测试全绿、事件序列金片零变化）。
3. 不满足任一条 → **登记不拆**（在 HANDOFF 对应条目写明构成表结论："558 行中 X 为编排样板、Y 为状态字段，无内聚可拆簇"），这同样是交付。
4. 若拆：类名语义化（禁 Ops/Support/Helper/Facade/Util）；`check-file-size` 基线若含 AgentEngine 计数则 `--write` 收紧；Modulith/引擎边界测试绿。

```text
refactor(agent): AgentEngine 558 行点检——拆出 Xxx（或 docs: 登记不拆结论）
```

## 7. P3-5 ElasticsearchV8RetrieveRepository 482 行点检

同 P3-4 方法论，对象 `backend/retrieval-engine/.../elasticsearch/ElasticsearchV8RetrieveRepository.java`（482 行；同包已有 IndexWriter 319 / SearchClient 157 的先例切分）。

1. 构成表：检索查询组装 / 映射与索引文档化 / bulk 写 / 连接与探活各占多少。
2. 拆分判据同三条；同包既有两协作者说明该包接受多文件切分，若 482 中确有与检索无关的 bulk/映射段，优先拆到既有 `IndexWriter`/新 `Searcher` 语义位而不是新造层。
3. 引擎 IT（真 PG 面 ES 相关用例）与 retrieval-engine 158 测试全绿；D17 语义不动（ES 是三上线引擎之一）。

```text
refactor(retrieval): ES 仓库 482 行点检——…（或 docs: 登记）
```

## 8. P3-6 chunks/by-id 404 修复（唯一功能性 bug 修复）

**已知根因**（§0.3 F-6）：agent 消息引用载荷携带的是 knowledgeId，挂件 `GET /api/v1/embed/{channelId}/chunks/{chunkId}` 按 chunkId 解析 ⇒ 404；且 refs 基本为空。

1. **复现先行**（dev 栈已在跑：后端 8083 / console 5173 / widget 5174；GAC 租户有带 KB 的历史 agent 会话可用；agent-chat 需 agentId 的 dev E2E 速查在 HANDOFF）：跑一轮 agent-chat，抓消息 references 载荷与点击引用的 404，记录载荷原文。
2. 定位载荷装配点：`rg -n 'reference|citation|refs' backend/app/src/main/java/com/ragagent/session backend/app/src/main/java/com/ragagent/agenttools`（重点 `AgentToolDataBackends`/`AgentStreamBridge`/`QaTurnFinalizer` 一带），确认引用条目的 id 语义与 refs 填充点。
3. 修复：载荷按端点契约携带 **chunkId**（必要时同带 knowledgeId 供跳转 KB 详情）；refs 为空的装配缺口一并补（检索工具结果→引用条目的映射）。
4. **契约纪律**：`contract.refresh=false` 先跑相关契约测试收集 diff——若金片断言了旧 id 值，这是"修 bug 的有意值变化"，逐文件审查后定向重录并在提交说明列出；前端 `chat-kit` 的 `referenceSources.ts`/`citationChunkCache` 若按 knowledgeId 解析需同步（前端类型重生成 + 861 测试）。
5. 新增回归：embed chunks 契约测试一条（带 chunkId 的载荷 → 200 + 内容），防回潮。

```text
fix(embed): agent 引用载荷改按 chunkId 解析并补全 refs
```

停止条件：复现失败（当前 dev 数据无法构造引用）→ 用单测在载荷装配层构造最小复现；仍无法定位真实装配点 → 登记停批，不盲改。

## 9. P3-7 审计展示名（条件任务：先核实 UI 存在）

1. 核实 console 是否有审计列表页（rg `audit` frontend/apps/console/src；查路由）。**无 UI → 只登记**（HANDOFF 记"审计展示名：无消费 UI，维持缓做"），不写代码，跳到 P3-8。
2. 有 UI：后端 `AuditLogListRespVo` 增加可选 `display_name`（按 user_id 批量解析 email/展示名，单查询批量 IN，不做 N+1）；OpenAPI 快照经审查后重录；前端列表渲染该列。
3. 金片纪律同 P3-6（新增字段 → 相关响应金片定向重录，逐文件 diff 审查；`audit-golden-refresh.py` 语义审计跑一遍）。

```text
feat(audit): 审计列表带操作者展示名
```

## 10. P3-8 客户头像暴露（avatar 只存不用 → 挂件展示）

1. 核实存储端：customer.avatar 由 SSO `picture` claim 落库（`CustomerIdentityToken` 解析）；`/viewer` 现返回 `customerId`+`displayName`——在 viewer 响应补 `avatar`（可选字段，空串缺省）。
2. 挂件 `chat-kit` 头部/消息区按 avatar 渲染（空则维持现状占位）；涉及新 UI 文案走 `check-i18n` 七语种。
3. 契约纪律：viewer 响应金片定向重录 + OpenAPI 重录 + `check:api` 前端类型再生成。
4. 安全自检：avatar URL 必须仍是 http(s) 且 ≤500 字符的既有校验产物（`CustomerIdentityToken` 已在解析时丢弃不合法值），渲染侧不得新增外链放行。

```text
feat(channel): 挂件展示客户头像（viewer 载荷补 avatar）
```

## 11. P3-9 console 路由前缀 `/platform` → `/console`（纯前端）

依据 §0.3 F-7 的既有评估（~30 文件/100 行，后端/nginx/API 零改动）。

1. 前端改前缀：console 路由 base、全部 `router.push`/`<router-link>`/`useRoute` 判分支/菜单高亮逻辑中的 `/platform` 字面量 → `/console`；vite 代理若有引用一并核。
2. **旧链接兼容（默认做，可整段删除回退）**：路由 catch-all 加一条 `/platform/:pathMatch(.*)` → 301/replace 到 `/console/...`；`Lite` 构建若存在 sessionStorage 键含 `platform` 字样，读旧值迁移到新键（一次性兼容读）。
3. **对账**：改完 `rg -n '/platform' frontend/apps frontend/packages` 清零（排除 node_modules/dist 与历史注释）；结果写进提交说明。**不加常驻守卫**（§0.1 第 5 条）。
4. 验证：console 861 前端测试 + type-check + build；手工 dev 冒烟三条：`/console` 首页、一条深层路由直达、`/platform/knowledge-bases` 旧链接跳转。

```text
refactor(console): 路由前缀 /platform → /console 并保留旧链接跳转
```

## 12. P3-10 wrapperFiles 基线复核收紧

1. 读 `scripts/baselines/tenant-sql-exceptions.json` 的 `wrapperFiles` 块；逐文件核实：文件仍存在 / 仍含登记时引用的 Wrapper 手写条件形态 / 登记理由仍成立。
2. 三种处置：已不存在或已重构 → 删条目；理由不成立 → 删条目（若 SQL 已无谓词）；成立 → 保留并补一行注记。`--write` 收紧，只减不增。
3. 红态探针：临时恢复一个已删文件名进基线 → 守卫对账红 → 还原。

```text
refactor(persistence): wrapperFiles 登记复核收紧
```

---

## 13. P3-11 前端包管理翻案回 pnpm（约 1 天）

**性质**：用户 2026-12-05 拍板回归蓝图 5.9 选型；FS-S0 落 npm workspaces 为无裁决漂移。纯前端/CI/构建面，后端零触碰；预期**对外契约零变化**。触点清单见 §0.3 F-13。

### 13.1 步骤

1. **版本锚定**：`frontend/package.json` 加 `"packageManager": "pnpm@<官方最新稳定版，实测锁>"`；不设 `shamefully-hoist`（严格模式即本项收益来源）。
2. **迁移**：在 `frontend/` 执行 `pnpm import`（从 `package-lock.json` 生成 `pnpm-lock.yaml` 保版本）→ 新建 `pnpm-workspace.yaml`（`apps/*`、`packages/*`）→ 核对 lock 中 `file:vendor/xlsx-*.tgz` 仍为 file: 协议引用（Dockerfile:37 的"先拷 vendor 再装"流程不变）→ 删 `package-lock.json`、`patch-package` 依赖与 `postinstall` 脚本。
3. **补丁机制重做**：唯一补丁 `patches/tdesign-vue-next+1.19.2.patch` 用 `pnpm patch tdesign-vue-next@1.19.2` 重做（生成 `pnpm.patchedDependencies` 段与 pnpm 版补丁文件），删旧 patch 文件；干净安装后验证补丁真实生效（页面渲染抽检）。
4. **脚本面**：根 `package.json` 9 处 `npm run xxx -w @ragagent/yyy` 改 `pnpm --filter @ragagent/yyy run xxx`；`tsx --test` 等直跑命令保持。
5. **CI/构建面**：`.github/workflows/ci.yml` 前端 job（`pnpm/action-setup` + `cache: pnpm` + `pnpm install --frozen-lockfile`，四命令改 pnpm）；`frontend/Dockerfile`（corepack enable pnpm + install `--frozen-lockfile`，vendor tgz 先拷流程保持）；`deploy/build-images.sh:53/55`；AGENTS.md 前端行、HANDOFF 入口、docs/24 等命令口径同步——`rg -n 'npm'` 逐处过，只改命令口径不改叙事。
6. **严格模式兜底（收益兑现点）**：`rm -rf node_modules && pnpm install --frozen-lockfile` 干净重装后跑全前端门（type-check 双应用 / 861 测试 / build console+widget / check:api / check-i18n / scan-i18n-gaps）。npm 提升侥幸工作的未声明依赖在此暴露：**正确修法=把缺失依赖补进对应包 package.json**；暴露面超限见拍板项 7。
7. **dev 与镜像冒烟**：pnpm 环境起 5173/5174，console 首页与 widget `/embed.html` 各 200、代理 401 抽检；Docker 前端镜像本地构建通过（与 CI docker job 同口径命令）。

### 13.2 验收与提交

- 验收=13.1-6/7 全绿 + `rg 'package-lock.json|patch-package' frontend` 清零。
- 完成后回填蓝图 §11.2 ADR-C 行的执行 SHA（同一提交内完成）。
- 停止条件：`pnpm import` 对 file: tgz 依赖处理异常 / 补丁重做失败（上游版本已变）→ 上报该具体问题，不硬迁。

```text
build(frontend): 包管理翻案回 pnpm（锁/补丁/CI/Dockerfile 同步）
```

## 14. P3-12 MapStruct 全量翻案（1.5~2 天）

**性质**：用户 2026-12-05 拍板全量翻案，回归蓝图 5.9/D14 与 furnace 形态。迁移面=12 目录 30 类 1,845 行（§0.3 F-14）。**验收红线：VO 形状不变 ⇒ 金片/OpenAPI 零漂移，任何漂移即停。**

### 14.1 步骤

1. **清单与形态先行**：30 类逐一打标——**纯映射**（字段搬运，@Mapper 直接吃）/ **带逻辑映射**（default 方法 / `@AfterMapping` / `qualifiedByName` 表达进接口）/ **编排型**（>50% 是调用编排而非映射——登记排除不强迁，拍板项 8）。同时读 2~3 个代表类确认调用形态：静态工具 or Spring bean——静态工具形态用 `@Mapper` + `INSTANCE = Mappers.getMapper(...)` 保持调用面零改动；bean 形态用 `componentModel="spring"` 注入；**全批统一一种**，与仓内既有 DI 风格一致。清单落台账。
2. **依赖**：根 pom 版本属性 + dependencyManagement 仅此一处——`org.mapstruct:mapstruct`、`mapstruct-processor`、`lombok-mapstruct-binding`（实体/BO 是 Lombok 产物，缺绑定件生成器两侧互不可见）；版本以官方当前稳定 1.6.x 实测锁。processor 只配 app 模块（引擎三模块零映射面）。
3. **分域小批迁移**（建议 4 批：favorite+audit+websearch+vectorstore 8 类热身 → auth+storage+model+agentmanagement 10 → knowledge 6（最大域）→ session+channel+memory 6）：
   - 手写类替换为 `@Mapper` 接口，类内逻辑以 default 方法承载，**不留接口外伴生手写类**；javadoc 与包内现有类同格式（中文注释 + `@author`），`-Werror` reference 自查；
   - **ID 边界纪律**：对象 ID 的 `Long→String` 一律经 `IdCodec`（自定义映射方法引用；`List<Long>→List<String>` 逐处显式方法，禁 MapStruct 默认转换兜底）；null 语义逐类与原实现对齐（"源 null→目标 null"与手写跳过语义的差异即行为变化，清单标注）；
   - 每批闸门：该域测试定向 + `mvn -B -pl backend/app -am test`（先 install 上游，§0.1-9 坑）+ 批末全量 verify。
4. **收尾**：`check-dead-members` 绿（30 个旧类删净）；package-info 叙事与四个 gen 脚本同步；ArchUnit 四后缀禁令天然合规。
5. **契约证明**：全量 verify 后受影响域契约测试族以 `contract.refresh=false` 跑——**预期零 diff**；OpenApiExportTest + 前端 `check:api` 逐字一致。

### 14.2 验收与提交

- 4707 基线全绿（测试数仅允许因删旁路测试而减少并逐条解释）；金片/OpenAPI 零漂移；编排型排除清单带理由。
- 完成后回填蓝图 §11.2 ADR-D 行的执行 SHA（同一提交内完成）。

```text
refactor(app): MapStruct 全量翻案——30 类手写装配迁 @Mapper（VO 零漂移）
```

## 15. 终验矩阵（全部实跑，记录真实命令与退出码）

```bash
export JAVA_HOME=$(brew --prefix openjdk@21) && export PATH="$JAVA_HOME/bin:$PATH"
mvn -B clean verify          # F-11 基线对账：app 4707±新测试数（减少必须解释）· 64 守卫
bash scripts/run-guards.sh
# P3-6/7/8 触后端契约 → 真 PG IT：
RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify   # 先 install 上游（坑 0.1-9）
python3 scripts/dev/verify-pg-tenant-isolation-reports.py backend/app/target/failsafe-reports
bash scripts/dev/ci-smoke.sh        # P3-1 修复后不再需要手工恢复 generated-migrations
cd frontend && pnpm run type-check && pnpm test && pnpm run check:api && pnpm run build && pnpm run check-i18n && pnpm run scan-i18n-gaps   # P3-11 完成后一律 pnpm 口径
```

对账要求：测试数与 F-11 逐模块对比，新增/减少逐条解释；金片重录清单（P3-6/7/8）逐文件列 diff 摘要；守卫恒 64；OpenAPI 快照变化仅限新增可选字段与既有审查记录。

## 16. 拍板项（执行中需停下确认）

| # | 决策点 | 默认动作 |
|---|---|---|
| 1 | P3-1 默认法（改绑 generate-resources）不成立时的备选法（exec rm+copy 原子化） | 直接执行备选，提交说明记录两法证据 |
| 2 | P3-4/P3-5 点检结论为"不拆" | 按登记交付，无需确认（判据三条已定） |
| 3 | P3-7 无审计消费 UI | 登记跳过，无需确认 |
| 4 | P3-9 旧链接兼容层的取舍 | 默认做（整段可删回退）；若引入超过 50 行复杂度则停下问 |
| 5 | 任何金片 diff 中出现"值变化之外"的结构差异（字段增删/键序变） | **立即停**，逐文件上报 |
| 6 | 推送 | **一律等用户确认**，本批只到本地 commit |
| 7 | P3-11 严格模式暴露的未声明依赖超 15 处，或无法用"补声明依赖"解决 | 停下上报；`shamefully-hoist` 仅在用户点头后作为临时手段 |
| 8 | P3-12 识别出编排型装配类（>50% 非映射逻辑） | 登记排除并说明理由，不强迁；排除清单入提交说明 |

## 17. 实施台账（执行 Agent 填写）

| 任务 | 状态 | 提交 SHA | 实际验证 | 遗留/偏差 |
|---|---|---|---|---|
| P0 基线 | 完成 | —（分支起点 `b3cf132a1`+2 文档提交） | app 4707/0/0/1 · framework 236 · model-runtime 299（跳 1）· retrieval 158 · agent 168；64 守卫；前端 type-check；与 F-11 一致 | 分支 `v0.12.6` 已存在且领先 b3cf132a1 两个注释清理提交 |
| DOC-1 蓝图终态章 | 完成 | `fbb9bd006` | §11 新章 + 4 处内嵌；doc-truth/reference/known-gaps 绿 | 无 |
| P3-1 D-06 | 完成 | `9aa0e4fbc` | 两次 `clean verify` 后目录均含 V1~V6；verify 后直接 `ci-smoke` 绿、64 守卫 | **顺带修复红线**：`836ad5aa3` 改 V1 注释致 checksum 漂移，恢复提交 `56508c62a` |
| P3-2 D-05 | 完成 | `d0803b2d2` | SCC 4=4；解环 0 / 登记 4；`package_scc_justification` 增补；探针红 | 全部为允许内聚环（3 插件模式 + 1 storage 域内分层） |
| P3-3 D-09 | 完成 | `ecb9746c0` | 基线 6→40 边；新增 37（方案 34 为漏减 3 条已消失边）；陈旧 3 整边 + 1 类清理；探针红 | 3 条基线边随 wiki/system 并入消失 |
| P3-4 AgentEngine | 完成 | `fe26cd5bd` | 558 行构成表；最大簇 127 行、移出后 ~431 行；登记不拆 | 无 |
| P3-5 ES 仓库 | 完成 | `72e5fd3c5` | 482 行构成表；最大簇 108 行、移出后 ~374；登记不拆 | 无 |
| P3-6 chunks 404 | 完成 | `ecfdf957c` | dev 库 agent 消息 refs=[] 复现；桥接层单测 14/14；相关契约 116/116；embed 金片既有覆盖 | 前端无需改（`resolveCitationChunkId` 已按 chunkId 契约） |
| P3-7 审计展示名 | 完成 | `4de8f5795` | Audit 21/21；审计契约 63/63；前端 861；OpenAPI 仅 +`actorDisplayName` | 改为 D25 端口反转（audit.api 声明 / auth 实现）以破 audit⇄auth 环；顺带修 TenantMembers snake/camel |
| P3-8 avatar | 完成 | `29255461f` | 前端 862 + type-check + build | 后端 /viewer 与类型已带 avatar，方案 F-10 过时 |
| P3-9 路由前缀 | 完成 | `2ce83e45a` | 前端 864 + type-check + build；dev `/console` 与 `/platform` 均 200 | 核心改名早前批次已完成；本批只补兼容层 |
| P3-10 wrapperFiles | 完成 | `921da8b77` | 17 条保留；TenantConditionManifestTest 5/5；探针红 | 无删除项；补复核注记 |
| P3-11 pnpm 翻案 | 完成 | `6a5030816` | frozen install / type-check / 864 tests / check:api / build / i18n / scan 全绿；dev 5173/5174 冒烟；Docker 前端镜像构建通过 | AGENTS.md 前端命令行待用户并发改动落定后同步 |
| P3-12 MapStruct 翻案 | 完成 | `e5ada9036` | 14 类迁 `@Mapper`；4 类特殊形态排除；verify app 4712/0/0/1、64 守卫；金片/OpenAPI 零 diff | **F-14 计数修正**：30 个 `*.java` 含 12 个 package-info，实际 18 类 / 1,797 行 |
| 终验矩阵 | 完成 | 本行所在 docs commit | `mvn -B clean verify` app 4712/0/0/1 · framework 236 · model-runtime 299（跳 1）· retrieval 158 · agent 168；独立 `run-guards.sh` 64 绿；真 PG IT surefire 4712/0/0/0 + failsafe 44/0/0/0，租户报告 20+9 PASS；`ci-smoke` `/health=200`、文档 404；前端 864 + type-check + check:api + build + check-i18n + scan-i18n-gaps；前端镜像构建通过（144MB） | 测试 +5 已解释（P3-6 三条 + P3-7 两条）；金片/OpenAPI/schema.d.ts 零 diff；AGENTS.md 用户并发改动未纳入本批提交 |
