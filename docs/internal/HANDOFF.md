# ragagent 后端重构交接文档（2026-11-19 起）

> **定位**：本仓库自 2026-11-19 起当作新项目起点，只做**后端分包与目录结构重构**。历史开发过程（v0.1.0~v0.11.x）不在本文累积，全部在归档。
> **范围**：抽取 `docs/blueprint/architecture-blueprint.md` 中"后端分包与目录结构"一项；不做蓝图整体重建。
> **方案**：`docs/internal/plans/backend-package-restructure-2026-11-19.md`（边界、五批判据、搬家风险清单、为何不做包名对齐）。
> **归档**：v0.1.0 · v0.2.0 · v0.10.x 三份全文快照，索引见 §13。
> **纪律**：只留活信息；历史走归档 + `git log --grep`。
> **分支**：`v0.11.x`（2026-11-08 自 `v0.10.x` 的 `b419993ac` 切出）。

## 🤖 构建/测试入口（Agent 必读）

- 日常迭代：`bash scripts/dev/fast-check.sh`（约 4 分钟；跳过 `@SpringBootTest` / `@Tag("slow")`，含 64 守卫）。
- PR / 发布：`mvn -B clean verify`（全量 app 测试 + 64 守卫 + javadoc，约 8～9 分钟）。
- 完整约定见 [`AGENTS.md`](../../AGENTS.md)；快慢分层见 `docs/24-测试体系与质量门禁.md` §24.9。
- **不要用 `mvn test` 替代全量门**；fast 档不是交付依据。

## 🚩 2026-12-06 部署角色开关：api / worker 可拆（默认单容器）

**状态**：代码与编排已落，**默认单容器，行为与改动前完全一致**（不设任何新变量即走原路径）。

- **一个开关**：`ragagent.worker-enabled` ← `RAGAGENT_WORKER_ENABLED`（回落旧名 `JOBRUNR_WORKER_ENABLED`，二者等价）。`true` = 同进程兼跑后台面（JobRunr worker、outbox 中继、IM 长连接）；`false` = 纯 api。
- **派生三处**：`jobrunr.background-job-server.enabled`、`jobrunr.job-scheduler.enabled`（此前硬编码 `true`，导致 api 角色关不掉 outbox 中继）、`ImChannelLifecycleService#startChannelsOnReady` 的角色闸门。api 角色仍保留该 bean——渠道 CRUD 与按 agent 删除走同一入口。
- **编排**：新增 `deploy/docker-compose.worker.yml` 叠加文件（`app` 降为纯 api + 新增 `app-worker`，用 `extends` 继承同源 env，只覆写开关）；`docker-compose.prod.yml` 保持单容器并显式写 `RAGAGENT_WORKER_ENABLED: "true"`。已用 `docker compose config` 校验单文件与叠加两种形态。
- **文档**：`docs/28-部署基线.md` 新增 §28.4.1（角色表、前置条件、回退步骤）；`deploy/env.prod.example` 补开关说明。
- **测试**：`DeploymentRolePropertiesTest` 3 条钉住占位符链（默认 true / 新名关三处 / 旧名回落）；`ImChannelRoleGateTest` 1 条钉住 api 角色早退且不触碰运行时。
- **多副本**：outbox 中继已改为 `FOR UPDATE SKIP LOCKED` 原子领取 + 租约回收（V12），`app-worker` 不再限制单副本；见下一条。

## 🚩 2026-12-06 outbox 多副本安全：原子领取 + 租约回收 + 幂等前置

**状态**：已落，`app-worker` 可多副本。此前 relay 是裸 `SELECT ... WHERE status='pending'`，两个中继会领到同一批行各自 enqueue。

- **V12** `job_outbox.dispatched_at` + 部分索引 `(dispatched_at) WHERE status='dispatched'`；`TestSchema` 同步（否则 `check-schema-parity` 红）。
- **仓储**：`pending(limit)` → `claim(limit)`（`UPDATE ... WHERE id IN (SELECT ... FOR UPDATE SKIP LOCKED) RETURNING ...`，一条语句完成"选中 + 置 dispatched + 写租约"）；新增 `reclaimExpired(cutoff)`（有预算回 pending / 预算耗尽转 dead，均清租约）与 `isSent(id)`；删除 `markDispatched`（被 claim 吸收）。
- **relay**：每轮 `reclaimExpired(now - 租约) → claim(100) → enqueue`；租约 `RAGAGENT_OUTBOX_LEASE_MINUTES`（默认 30，必须大于单任务 P99，否则健康任务被误回收成并发重复）；成功路径不再改状态，收口仍由 handler 的 `markSent` 完成；enqueue 失败照旧 `markFailed`。
- **handler**：`run` 开头 `isSent` 前置——租约回收重投已收口的行时直接跳过，不重复跑业务。
- **测试**：`OutboxClaimSqlGuardTest`（语句必须带行锁 + SKIP LOCKED + 同时置 dispatched/租约）、`OutboxJobRequestHandlerTest` 新增重复投递跳过 1 条、`JobOutboxExecutionIT` 新增 3 条（并发 claim 不相交 / claim 写租约 / 租约回收与耗尽转 dead）。
- **红态探针**：删掉 `FOR UPDATE SKIP LOCKED` → `OutboxClaimSqlGuardTest` 红；**注意**并发 IT 在去掉锁后仍绿（两个领取窗口太窄，压不出交错），所以安全前提钉在语句文本上而不是只靠并发用例。
- **验收**：真 PG `-Pit` `JobOutboxExecutionIT` **5/5**；全量 `mvn -B clean verify` 见本节末。
- **确定性 jobId（已加，第二道防线）**：job id = `UUID.nameUUIDFromBytes("job_outbox:" + id)`。**实测 JobRunr 9.0.1 同 id 重复 `enqueue`/`create` 均幂等忽略**（不抛异常、表内仍 1 行），故租约回收重投不会产生第二个 job。回归哨兵 `JobRunrJobIdIdempotencyIT`：升级 JobRunr 后若语义变为抛主键异常，relay 的 catch 会把正常行误判失败，必须先改 relay 再升级。

## 🚩 2026-12-06 v0.12.7 C 端身份地基 + 运行时预算（分支 `v0.12.7`）

**状态**：批 A/B/C 全部落地并本地提交（**未推送**）。方案：`docs/internal/plans/c-end-identity-and-runtime-budgets-2026-12-06.md`（执行台账与 16 条偏差同文档 §9/§10）。

- **批 A 身份地基**：V7 `passports.issuer` + `passport_identifiers`（HMAC 查找/AES `pid:v1:` 密文，D 类 system_only）+ `customer_deletions`（A 类；平台级 tenant_id=0）；`ensure` 改 `HostIdentity`（issuer/phone/email claim，手机号命中只追加标识并审计，legacy 明文列双读回填）；租户级/平台级两级注销；宿主 `POST /api/open/v1/passports/delete`（API Key full-access、issuer 收敛、幂等 200）；平台风控 `GET /api/admin/v1/system/passports` + `PUT .../{id}/status`（sysadmin），passport status 在 ensure/isActive/findProfile 生效。
- **批 B 渠道与隔离**：IM 主体改 `im_user:<platform>:<openid>`（隐私缺陷修复）；V8 IM 绑定（客户域端口 + 「绑定 <code>」指令 + 绑定后 `customer:<id>` 主体，会话读取放行仅限 IM 链路 imPlatform）；IM 附件异步入库彻底关闭（D11）；隔离守卫 M3 假设修正 + 新增 M4（记忆端点不得收主体参数）+ CustomerRow 字段集断言。
- **批 C 运行时预算**：V9 embed 访客限流两列（per-IP → 访客/客户桶 → 渠道全局，四段）；V10 `token_usage_buckets`（租户+主体两行、小时/日桶、原子累加）+ `tenants.risk_control_config`；NORMAL/Agent 主链 usage 聚合落 `messages.usage` 并记账；`QaEntryRunner.prepare*` 预检 429（租户/用户/匿名访客 visitor 桶）+ 后台入口租户预检；80%/100% 审计 `token.budget_threshold`（只落库）；平台风控页签（全局 9 键设置行 + 租户四档读写编辑器）。
- **终验（2026-12-06）**：`mvn -B clean verify` **app 4752/0/0/1**、framework 236、model-runtime 299（跳 1）、retrieval 158、agent 168；**64 守卫**；金片变化仅 embed 行两条新键、`adm-settings-list(-after)` 9 条 risk_control、新增端点/OpenAPI。
  真 PG：`-Pit` **failsafe 44/0/0/0**（含 PostgresTenantIsolationIT 20、PostgresTenantLineAutoIT 9）、`SchemaBaselineContractTest` 1/0（V1~V10 全量 schema/RLS）、`verify-pg-tenant-isolation-reports.py` 20+9 PASS；`ci-smoke` `/health=200`、`/v3/api-docs` 与 `/scalar` 404。
  dev 库：V7~V10 全部应用（flyway version 10）、`embed_channels` 两访客限流列、`PassportIdentityMigrator` 新增标识 1 行、`/health=200`。前端：type-check + 864 测试 + `check:api` + build + `check-i18n`/gaps 全绿。
- **未接入（登记）**：建议/标题两处模型调用的用量记账；告警邮件发送（D14 只落库）；租户侧「用量」只读页（C2.6）；自定义 `iss` 宿主的自助平台注销（需租户级 issuer 配置）。

## 🚩 2026-12-05 第一阶段关账 + P3 卫生批（分支 `v0.12.6`）

**状态**：收官（P3 全部完成；分支本地提交，**未推送**）。方案：`docs/internal/plans/stage1-closeout-and-p3-hygiene-2026-12-05.md`。

- **P0 基线**：`mvn -B clean verify` app 4707/0/0/1 · framework 236 · model-runtime 299（跳 1）· retrieval 158 · agent 168；64 守卫；前端 type-check 通过。与方案 F-11 完全一致。
- **DOC-1**（`fbb9bd006`）：蓝图追加 §11 第一阶段终态（§7 八条对账 + D1~D27 终态表 + ADR-A~M + 偏离汇总 + 二阶段指针），并加 4 处 dated 内嵌标注；方案文档同 commit 入库。
- **P3-1 D-06**：`backend/app/pom.xml` 的 `prune-generated-migrations` 由 `initialize` 改绑 `generate-resources`，消除 javadoc 分叉"重跑 prune、不重跑 sync"导致的目录丢失。验证：两次 `mvn -B clean verify` 结束后 `build/generated-migrations` 均含 V1~V6；verify 后直接 `ci-smoke` 通过、`run-guards.sh` 64 绿。
- **红线顺带修复**：`836ad5aa3`（docs comments）改了 `V1__baseline.sql` 两行注释，Flyway checksum 由 -379391668 漂到 -2115991921，dev 库 validate 失败；已按 `b3cf132a1` 原文恢复（checksum 与 dev 库一致），单独提交 `56508c62a`（`fix(migrations)`）。
- **P3-2 D-05**：`package-cycles.baseline.json` 4 组逐一复核——embedding/provider、rerank/provider、retrieval.engine/9 engines 为守卫 R9 头注已登记的插件模式内聚环；storage `api/fileserve/provider/service/support` 为单域内分层内聚，回边由 `StoragePaths`/`OpenedFile` 两个 `fileserve` 公开面共享类型造成，下沉到 api 会改 3 个外部域 15 处 import 与公开面归属，超出纯等价卫生范畴。结论：**解环 0 组 / 登记保留 4 组**，基线增补 `package_scc_justification`；红态探针（从基线移除 storage 组 → 守卫 `✗ 新增/变形`）有效。
- **P3-3 D-09**：`check-domain-contracts.py --write` 把基线 `6→40` 条边（276 类）。方案预估新增 34 条，实测 **37 条**——3 条基线边已因 `wiki` 内嵌 `knowledge`、`system` 并入 `auth` 而消失（`knowledge→wiki`/`system→auth`/`wiki→knowledge`），40−3=37。档位：39 条 level-ok（目标 api/dto；`channel→storage`/`knowledge→storage`/`session→storage` 的 fileserve/support 是 storage 公开面）+ 1 条 intra-family。陈旧登记清理：上述 3 条整边 + `session→agentmanagement` 的 `SessionAgentQaService`。红态探针：临时造 `favorite→knowledge.service` import → `✗ 域间依赖方向违规` → 还原。
- **P3-4 AgentEngine 点检**：558 行构成表见 §11.1.1；最大内聚簇 127 行、移出后仍 ~431 行、重逻辑已在六个协作者 ⇒ 不满足拆分三判据，**登记不拆**。
- **P3-5 ES 仓库点检**：482 行构成表见 §11.1.1；最大内聚簇 108 行、移出后仍 ~374 行，bulk/查询面已在 `IndexWriter`(319)/`SearchClient`(157) ⇒ 不满足三判据，**登记不拆**。
- **P3-6 chunks/by-id 404**：复现证据——dev 库 agent 会话 assistant 消息 `knowledge_references=[]`（同租户 quick-answer classic 路径有 4~5 条且 `id` 就是 chunkId）；前端 `citationMarkdown` 注释已说明文档级标记必须经 refs 解析到真实 chunkId。修法：新增 `session/conversation/ToolResultReferenceExtractor`，从 `search_results`/`grep_results`/`knowledge_chunks_list` 提取引用（id=`chunkId`，FAQ 取 `faqId`，同时保留 `knowledgeId`），按 id 去重并入消息引用并补发 references 事件；桥接层只加一处收口调用。回归：`AgentStreamBridgeTest` 新增 3 条（chunkId+FAQ 映射 / 跨工具去重 / citations 关闭丢弃），14/14 绿；相关契约测试 116/116 绿。embed chunks 端点既有 `emb-pub-chunk-ok/404/403` 金片覆盖“带 chunkId → 200+内容”。
- **P3-7 审计展示名**：UI 已存在（平台 `SystemAuditLog`、租户 `TenantMembers` 审计 tab、KB 活动流）。`AuditLogItemVo` 增可选 `actorDisplayName`（`NON_EMPTY`，既有 15 键字节不变）。展示名走 D25 端口反转：`audit.api.AuditActorLookupPort`（audit 声明）+ `auth.adapter.AuditActorLookupAdapter`（auth 实现，username→email 回退），避免 `audit ⇄ auth` 包级环；解析下沉 `AuditActorNameResolver`（一页一次批量 IN，目录失败降级空表）。前端三处优先展示 `actorDisplayName`，顺带修 `TenantMembers` 的 `actor_userId` snake/camel 混用。验收：Audit 定向 21/21、审计相关契约 63/63、前端 861 + `check:api` + type-check 绿；OpenAPI 快照语义 diff 仅新增 `actorDisplayName`。
- **P3-8 客户头像**：后端 `/viewer` 与 `EmbedViewer` 类型本已带 `avatar`（方案 F-10 的“无消费面”已过时）。本批在 `useEmbedBridge` 增 `viewerAvatar`（identity reset 同步清空），挂件头部在非 hero 态按 `<img :src>` 渲染（空串不占位，`alt/title` 用 displayName），未新增外链放行。验收：前端 862 + type-check + build 绿；source 守卫钉住“只走 img src、不得 v-html”。
- **P3-9 路由前缀**：`/platform → /console` 的核心改名已在早前批次落地（`rg '/platform'` 面清零）；本批补旧链接兼容层：router catch-all `/platform/:pathMatch(.*)*` → `/console/**` replace；Lite `ragagent_lite_last_path` 的存量 `/platform` 值一次性迁移。新增 2 条源码守卫测试；前端 864 + type-check + build 绿；dev SPA fallback `/console/...` 与 `/platform/...` 均 200（客户端重定向条件就绪）。唯一保留的 `/platform` 字面量就是兼容路由本身。
- **P3-10 wrapperFiles**：17 条逐文件复核：文件均存在、仍含 Wrapper 手写 `tenant` 条件，计数与 `TenantConditionManifestTest` 一致，无删除项；基线增补 `wrapperFilesReview` 复核注记（只加注记，不增条目）。红态探针：临时给已存在的 favorite Repository 造 1 条假登记 → 测试红（“Repository 租户条件计数与基线不一致”）→ 还原。
- **P3-11 pnpm 翻案**：`packageManager: pnpm@10.28.2`；`pnpm import` 在 `pnpm-workspace.yaml` 就位后重跑，workspace importers 保留原锁版本（tdesign 1.19.2 未漂）。删除 `package-lock.json`、`patch-package` 依赖与 postinstall；补丁改 `pnpm patch`/`patch-commit`，生成 `patches/tdesign-vue-next@1.19.2.patch` + `pnpm-workspace.yaml.patchedDependencies`。严格模式暴露未声明依赖，按「补声明」修复：`@ragagent/api-client`（chat-kit/console）、`@vue/compiler-sfc`（console/chat-kit）、`@xmldom/xmldom`/`typescript`/`vite`（chat-kit dev）、`@intlify/core-base`（console）、`katex`（chat-kit/widget）、根 `typescript@~5.9.3` 对齐 openapi-typescript peer。门禁：`pnpm install --frozen-lockfile` / type-check / 864 tests / check:api / build / check-i18n / scan-i18n-gaps 全绿；dev 5173/5174 冒烟（console 200、embed.html 200、代理 401）；前端镜像本地构建通过。**AGENTS.md 前端命令行未在本提交同步**：工作区存在非本批的未提交 AGENTS「代码规范」改动，避免混入归属不明内容，待其落定后随同提交。
- **P3-12 MapStruct 翻案**：根 pom + app pom 引入 `org.mapstruct:mapstruct` / `mapstruct-processor` **1.6.3**（processor `provided`，仅 app）。**方案 F-14 计数修正**：12 个 assembler 目录的 30 个 `*.java` 里 12 个是 `package-info`，实际手写装配类 **18 个 / 1,797 行**（非 30 类 / 1,845 行）。迁 **14 个** `@Mapper`：agentmanagement / auth / channel / favorite / knowledge×4 / memory / model / session / storage / vectorstore / websearch；统一 `@Mapper(unmappedTargetPolicy = ERROR)`（编译期零未映射），列表/分页壳与多签名保留 `default`/`static` 方法，ID 边界经 `@Named` IdCodec 方法（Favorite.resourceId、Auth UserInfo/Membership.tenantId、FaqEntry.id）。**排除 4 个**：`AuditLogAssembler`（actorDisplayName 需外部批量解析且双签名，16 键 record 构造保留手写）、`FaqExportAssembler`（字节 → ResponseEntity，非映射）、`StorageEngineAssembler`（探活/状态编排 + 多源参数）、`TenantInvitationBoxVos`（VO 持有者/工厂，无映射方法）。验收：`mvn -B clean verify` **app 4712/0/0/1**（较 F-11 +5 = P3-6 三条 + P3-7 两条）、framework 236、model-runtime 299（跳 1）、retrieval 158、agent 168；**64 守卫**；金片/OpenAPI 快照/schema.d.ts 零 diff。
- **终验（2026-12-05）**：独立 `run-guards.sh` 64 绿；真 PG IT `surefire 4712/0/0/0 + failsafe 44/0/0/0`，`verify-pg-tenant-isolation-reports.py` 20+9 全 PASS；`ci-smoke` `/health=200`、`/v3/api-docs` 与 `/scalar` 404；前端 864 + type-check + check:api + build + check-i18n + scan-i18n-gaps 全绿；前端镜像 `ragagent-ui:pnpm-smoke` 144MB。**AGENTS.md 前端命令行未同步**：工作区仍有非本批的「代码规范」未提交改动，保持原样未纳入本批任何提交。

## 🚩 2026-12-05 P1-1 Sa-Token 执行（分支 `v0.12.5`）

- 用户拍板 GO 后从 `v0.12.4` 开分支执行：`UserTokenService` 双 StpLogic（web 24h / web-refresh 7d）接管 login/refresh/logout/validate；登出/改密/成员移除吊销双逻辑全部会话；refresh 轮换保留 `refresh token is revoked` 文案。
- 依赖：`sa-token-core`/`sa-token-jackson`/`sa-token-redis-jackson` 1.46.0；**不引 starter**（其自动配置会多注册三个 Servlet filter）。`SaTokenWiring` 手工装 Jackson 模板 + Redis DAO；测试档排除 Redis DAO 回落内存 DAO。
- jjwt 清零：`JwtService`/`JwtProperties`/三依赖删除；`CustomerIdentityToken` 与 api-principal test-token 改 `framework.jsonbind.Hs256Jws`；沙箱票据无调用点随删。
- `V6__drop_auth_tokens.sql`；实体/仓储/Mapper、schema 片段/RLS、TestSchema 与属主/分类基线 63→62；schema 守卫新增 `DROP TABLE` 解析。
- OIDC state 密钥改 `RAGAGENT_AUTH_OIDC_STATE_SECRET`（`deploy/env.prod.example`/compose/.env.example 已更新）。
- 执行记录与偏离 D22~D25：`sa-token-migration-2026-11-22.md` §10；终验见该节 §10.3。
- **Embed SSO 回归修复**：历史匿名渠道切「可升级/必须登录」保存时 400 `SSO secret is required`——update 终局只有 `requireEnabledSecret`，而 create 才会自动生成；前端也没有先于保存的生成入口。修法：update 同口径 `ensureCreateSecret` 自动补密钥；前端保存前先轮换取得明文，并在无密钥时给显式「生成密钥」按钮。`EmbedContractTest` 新增回归 1 条。
- **Outbox relay 装配 bug（JR-2 遗留）**：`JobOutboxRelay` 上的 `@ConditionalOnBean(JobRequestScheduler)` 在组件扫描期求值，早于 JobRunr 自动配置 ⇒ relay 从未创建，`job_outbox` 只进不出（dev 两条 pending 挂了 12 小时）。改 `ObjectProvider` 运行期取 Bean；新增 `JobOutboxRelayWiringTest` 复现「用户配置在前、自动配置在后」顺序。GAC 的 3-2/3-3 两张图修复后重解析已 `completed`。
- **GAC 模型绑定**：`builtin-chat` 的 `baseUrl=${LLM_BASE_URL}` 在 dev 未展开，question-gen 报 1001020009；已把该 KB 的 `summary_model_id` 从 builtin-chat 切到已配置的 `deepseek-v4.1-flash-1017`（仅此 KB，未改全局默认）。

## 🚩 2026-12-05 P1-4 决策批 + P1-1 ST-0（分支 `v0.12.4`）

- **P1-4**：`p1-lock-cache-events-decisions-2026-12-04.md` 三 ADR——分布式锁继续自研（不引 Redisson，9 个锁类/租约/fail-open 已在）；两级缓存不立项（Caffeine 0 命中，无多副本 RTT 证据）；暂不引入 Modulith events（afterCommit 2 处业务落点已是正确形态，任务型提交后动作由 outbox 覆盖）。
- **P1-1 ST-0 → GO 执行（v0.12.5）**：用户 2026-12-05 拍板 GO；Sa-Token 1.46.0 三件（core/jackson/redis-jackson，不引 starter）承接 web/refresh 双逻辑会话；jjwt 清零（客户身份断言/API principal test-token 改 `Hs256Jws`）；V6 DROP `auth_tokens`；OIDC state 密钥改 `RAGAGENT_AUTH_OIDC_STATE_SECRET`。执行记录见 `sa-token-migration-2026-11-22.md` §10。
- **P1-3 M-0**：`docs/optimization/spikes/2026-12-04-mcp-java-sdk-spike.md`——MCP SDK 2.2.0 legacy 支持 2025-11-25、OAuth 注入与池化可，但 **JDK HttpClient 无逐跳 SSRF 钩子、源码无 `notifications/cancelled`**；按 D26 退回自研，M-3 改为自研缺口小批，不引入 mcp-core。
- **P1-3 M-4**：`2026-12-05-nimbus-oidc-assessment.md`——auth OIDC 的 code exchange/discovery 未实现、mcp OAuth 不校验 JWT/JWKS，无手写 JOSE 流程可收编；**不引入 Nimbus**（不适用，非暂缓）。
- **P1-3 M-1/M-2/M-3**：取消时发 `notifications/cancelled`（20/20）；删除审批 fail-open 开关（23/23）；自研缺口登记（list_changed/进度/结构化输出不做）见 `2026-12-05-mcp-self-developed-gaps.md`。M-4 Nimbus 不适用。

## 🚩 2026-12-05 P1-5 依赖收尾 + JR-0 盘点（分支 `v0.12.4`）

**状态**：P1-5 完成；P1-2 只完成 JR-0 盘点，JR-1 未开工。分支本地提交，**未推送**。

- **net.devh starter 删除**：docreader 手写 `ManagedChannel`，starter 无消费者；但它是 grpc-api/netty-shaded 1.63 的唯一传递来源，故显式补 `grpc-api/grpc-protobuf/grpc-stub/grpc-netty-shaded` 并统一 **1.66.0**。依赖树 net.devh 零残留；`DocReaderClientTest` 5/5。
- **OTLP 换官方 jar**：`io.opentelemetry.proto:opentelemetry-proto:**1.3.2-alpha**`（POM 依赖 protobuf 3.23.4，与仓内 3.25.5 同线）；不选最新 1.7.0-alpha（protobuf 4.31 与 docreader protoc 3.25.5 生成链冲突）。删除仓库根 `otlp-proto/` 4 份 proto、framework protobuf 插件、Dockerfile COPY 与游离目录白名单。
- **逐字节金样**：`OtlpHttpExporterTest#encodingGolden` 记录确定性 span 的 protobuf sha256 `913b11bb…`、LEN 431；切换官方 jar 后仍一致。
- **终验**：`mvn -B clean verify` framework **243**（+金样）、model-runtime 299（跳1）、retrieval 158、agent 168、app 4732（跳1）；63 守卫；冒烟 `/health=200`、文档 404。提交 `651e893b7`。
- **JR-0/JR-1/JR-2**：JobRunr **9.0.1** + V3 五系统表（S 类）+ V4/V5 outbox（`not_before`/`max_retries`/TaskID 去重）；五队列（memory/chunk/question/wiki/datasource）全部切 outbox→JobRunr，Redis/InProcess 队列族与 `RetryPolicy`/`RedisTaskQueueCore` 删除。**OSS 无 Spring 事务**（Pro）→ outbox：`JobOutboxWriter` 同事务写行，relay 投递，handler 收口 sent/dead。H2 回滚/提交 3/3、handler 2/2、PG `JobRunrStorageIT` **2/2**（去重+延迟）、app failsafe **44/0/0/0**；full verify app **4691**/framework 236/63 守卫。worker 默认开（`JOBRUNR_WORKER_ENABLED:true`），dashboard 默认关；runtime 端点保持 Lite（D16~D19）。

## 🚩 2026-12-05 蓝图 P0 收官（分支 `v0.12.4`）

**状态**：PRE + P0-2/P0-3/P0-4 完成；**P0-1 按用户 2026-12-04 拍板跳过**。分支 `v0.12.4` 本地提交，**未推送**。方案：`docs/internal/plans/blueprint-p0-p1-execution-plan-2026-12-04.md`（§14 台账已回填）。

- **P0-2 命名清零**：8 个 `*Support` 与 14 个停用引擎 `*Ops` 语义改名；`orGoZero→orZeroTime`（回落 `0001-01-01T00:00:00Z` 零值哨兵，不是 1970 纪元）；顺带清 `parseGoDuration*`/`isGoBlank`/`formatGoFloatF`/`EmbeddingStatusLine.go`；新增 ArchUnit 主码 `Ops/Support/Helper/Facade` 后缀禁令，`ProbeSupport` 红态探针有效。
- **P0-3 i18n B15**：旧设施删除已由 `79173b53c`（2026-11-28）完成、零残留；28 处 `expression` 全为内层已注册业务码透传，`expression-allowlist.tsv` 门禁输出 `expression:0`（28/28）；`DomainCodeMessagesTest` 补显式 en-US 与默认 bundle 等价断言；校对状态见 `proofing-status.md`（**工程完成；发布完成未达成**，机器初稿未人工校对）。
- **P0-4 Map 棘轮**：1,145 处分类（A 外部载荷 246 / B 动态配置 216 / C SQL 返回 0 / D Jackson 299 / E 内部拼装 384）；新增 `check-map-budget`（63 守卫）+ 分诊文档 `map-triage-2026-12-04.md`；C 类 SQL 返回 Map 已零残留。
- **终验（2026-12-05）**：`mvn -B clean verify` app **4732/0/0/1**、framework 242、model-runtime 299（跳 1）、retrieval 158、agent-engine 168；**63 守卫**；前端 861 + type-check + check:api + check-i18n + scan-i18n-gaps + build；冒烟 `/health=200`、API 文档 404；真 PG IT 41 未变（P0-1 跳过）。
- **提交**：`2b56e3d71`/`eb3a4f18e`（Go 命名）、`8429e5b86`（Support）、`3037c86ae`（Ops）、`92fe963bf`（ArchUnit）、`975422a32`/`747dd3502`（B15）、`9d66a4ce7`（Map）。
- **下一步**：P1-5（net.devh 删除 + otlp-proto→官方 jar）→ P1-2 JobRunr → P1-3 MCP → P1-4 决策批 → P1-1 Sa-Token 拍板门。

## 🚩 2026-12-04 Spring Boot 3.5.16 + Spring Modulith 1.4.14（分支 `v0.12.3`）

**状态**：BM-0~BM-7 已完成；方案 `docs/internal/plans/boot-3.5.16-spring-modulith-2026-12-04.md`。分支 `v0.12.3` 本地提交，**未推送**。

- **基线（BM-0）**：`mvn -B clean verify` 5589/0/0/2；62 守卫；前端 861；真 PG IT 41/0/0/0；冒烟；镜像。
- **Boot 3.5.16（BM-1）**：Spring 6.2 方法校验 `getAllValidationResults`→`getParameterValidationResults`；Jackson 2.21 非法 JSON `column 4→1`；OpenAPI 三处中文 description 修正（历史双重编码）并重生成 `schema.d.ts`。
- **Modulith 1.4.14（BM-2~5）**：`spring-modulith-api` compile / `core` test；ArchUnit 1.3.0→1.4.2；17 域 `@ApplicationModule` + 显式 `allowedDependencies`；公开面 `api`、`wiki`、`runtime`、`support`、`fileserve`；`McpWiring`→`mcp.config`；初始 3086 违例→0。
- **最终门禁（BM-7）**：`BusinessApplicationModulesVerifyTest` 无过滤 `verify()` + 17 域矩阵/公开面精确断言；三组红态演练（跨域实现、删除 allowedDep、模块环）均红后恢复；最终 `mvn -B clean verify` app **4730/0/0/1**，framework 241、model-runtime 299（跳 1）、retrieval 158、agent-engine 168；62 守卫；前端 861；PG IT 41；冒烟；镜像 jar+迁移。
- **偏差/后续**：`knowledge.wiki.api` 新增 `wiki` 公开面；ArchUnit 随 Modulith 升 1.4.2；D-06 已修（2026-12-05：prune 改绑 `generate-resources`，verify 后目录留存）；D-08 架构测试外网 DTD 偶发超时；D-09 域间契约基线仍 6 条（未整份重写）。
- **下一步 Sa-Token**：复用已稳定的 auth/customer/channel/session 边界，先盘点 JWT/API Key/RBAC/WebSocket/Embed/IM/租户上下文，再做灰度切换；不得回灌本批。

## 🚩 2026-12-03 数据访问治理专项（分支 `v0.12.2`）

**状态**：Task 0~14 已完成（Task 14 收尾提交待推送）；分支 `v0.12.2` 本地 13 个提交。方案：
[data-access-governance-2026-12-02.md](plans/data-access-governance-2026-12-02.md)（v2 + §1.1~§1.12 执行记录）。

- **Task 1 试点**：`mybatis-plus.mapper-locations` 主/测试两份配置；favorite 四条语句迁
  `resources/mapper/favorite/UserResourceFavoriteMapper.xml`；R-2 299→**295**；覆盖清单 4 条改
  `source=xml`。`MapperXmlContractTest` 用真实 MyBatis `XMLMapperBuilder` 解析 + namespace/方法/
  坏 XML 探针；`FavoriteXmlTenantLineTest` 验证 auto 档注入与跨租户 CRUD；真 PG 证据
  `PostgresTenantLineAutoIT#favoriteXmlCrudUnderAuto`（5/5 绿）。
- **Task 2 跨域属主前置**：①`ModelReferenceProvider`（model api 声明，knowledge/agentmanagement
  实现）替代 `ModelUsageMapper`；②`SuggestedQuestionQueryPort`（knowledge api）承接 4 条候选/标签/
  knowledge 展开 SQL（`findKbs` 改走 KnowledgeBaseMapper 注册的 selectList），`AgentQuestionMapper`
  删除；③`KnowledgeBaseTenantResolver`（retrieval.spi）替代 engine 直查 `knowledge_bases`。
  R-2 295→**292**；跨域基线 23→14；真 PG `PostgresTenantLineAutoIT` **6/6**（含向量 SPI + RLS
  跨租户）与 `PostgresTenantIsolationIT` **20/20**。
- **Task 3 小域**：vectorstore 6 + websearch 6 + customer 7 + passport 1 条语句迁 XML；
  `VectorStoreMapper`/`WebSearchProviderMapper` 的 jsonb 用 resultMap 读 + 参数 TypeHandler 写；
  customer XML 删除手写 tenant_id（TenantLine 注入，`CustomerXmlTenantLineTest` 证明显式 B + 上下文 A
  仍只返回 A）。新增 `VectorStoreReferenceProvider`（knowledge 实现），`VectorStoreConfigService`
  删除对 `knowledge_bases` 与自身 `JdbcTemplate` 的依赖（7 参构造，A7 条目同步摘除）。
  R-2 292→**272**；跨域基线 14→**13**；真 PG jsonb 往返
  `PostgresTenantLineAutoIT#vectorStoreXmlJsonbRoundTripOnPostgres`（7/7 绿）。
- **Task 4 auth/datasource/agentmanagement**：31 条迁 XML（API Key 12、Tenant 1、User 1、
  DataSource 5、SyncLog 7、CustomAgent 5），jsonb 两向全覆盖；`UserMapper.insertTenantless`
  的全限定注解随迁；配额适配器改走 `TenantRepository.adjustStorageUsed`（不再直注 Mapper/JdbcTemplate）。
  R-2 272→**241**；A7/直注基线同步摘除配额适配器。**保留项**：TenantAPIKey 的 4 条租户边界
  语句保留显式 tenant_id（系统管理员跨租户管理通道，改注入会跨租户越界），登记为
  `system-maintenance` 租户例外；CustomAgent 租户谓词保留本租户 CRUD 语义。
  `mvn -B clean verify` 绿；API Key 26+9+22、DataSource 38+50+25、Agent 3 等域测试全绿；
  RLS 侧由 `TenantRlsPolicyPostgresTest` 既有矩阵覆盖。
- **Task 5 session/channel（两切片提交）**：channel 24 条（ImChannel 10 / Embed 8 /
  ChannelSession 6）迁 XML；`ImChannelMapper#listByTenantWithAgent` 的跨域 JOIN 改为本表
  `listByTenant` + agentmanagement `AgentLookup` 过滤/补名（跨域基线 13→**12**）。
  session 22 条（Session 12 / Message 7 / MessageSuggestion 3）迁 XML；9 个 jsonb 列与
  `is_completed/is_fallback` 显式映射；`sessions` 列表的 `im_channel_sessions` join
  **登记为跨域 legacy 例外**（用 `LEFT JOIN` 的 src/agent 过滤与展示，去 join 需
  sessions 冗余列/专用读模型，不改分页语义）。R-2 241→**195**；session/channel
  契约与仓储测试全绿（SessionHttp 44、MessageHttp 23、MessageRepository 21、
  SessionQueryPaged 16、Embed 8、ImContract 1 等）；`mvn -B clean verify` 绿。

- **Task 6 mcp**：26 条迁 XML（metadata 7 / service 6 / approval 5 / OAuth token 5 /
  client 3）；jsonb 五列与加密 token/client_secret 两向 TypeHandler；updatePartial 的
  「未提供字段不动」与 refresh 租约 CAS 逐字保留。R-2 195→**169**；
  McpMetadata/OAuth Repository、McpServiceService、McpHttpContract、McpContract、
  OAuth Controller 等 111 项测试全绿；`mvn -B clean verify` 绿。

- **Task 7~10 wiki/knowledge/memory**：wiki 53 条、knowledge 31 条（Chunk 6 / KnowledgeTag 25）、
  memory 85 条全部迁 XML；`KnowledgeSpanRepository` 的 JdbcTemplate 语句迁
  `KnowledgeSpanMapper.xml`（PG ON CONFLICT 动态列 / H2 count→update/insert 保持）；
  grep 工具的 chunks/knowledges 直查收回 `knowledge.api.chunk.GrepChunkQueryPort`
  （三档正则方言；AgentToolKbBackends 去 JDBC）。**注解 SQL 299→0**；
  memory 的 bytea/halfvec 显式 TypeHandler/cast 保留。wiki/chunk/memory 相关 1221 项域测试
  与全量守卫全绿。

- **Task 11 第一批（维护/技能/工具库）**：`HousekeepingService`/`KnowledgeStartupRecovery`/
  `StartupTaskRecovery` 的 JdbcTemplate 语句迁 `KnowledgeMaintenanceMapper.xml` 与
  SyncLogRepository 方法（系统通道 `@IgnoreTenant` 保持）；`SkillCatalogService` 的引用检查
  迁 `CustomAgentMapper.xml`；D3 受控 SQL 去主库回退（`allow-main-fallback` 显式 opt-in，
  生产缺 ragagent_tool fail-closed）。A7/直注/JDBC 租户基线同步收紧；
  Housekeeping/Startup/Skill/工具测试与全量 `mvn -B clean verify` 绿。

- **Task 11 余量（storage，`bc2184df7`）**：StorageBackend/Resource 的 JdbcClient 语句迁
  `mapper/storage/*.xml`（config jsonb 双向 TypeHandler）；新增 `storage.api.TenantStorageBackendPort`
  （auth 实现）与 `StorageReferenceProvider`（knowledge 实现），storage 不再直查 tenants/
  knowledge_bases/knowledges；AgentWebPages 去 JdbcTemplate（SessionRepository + ResourceCatalogPort）；
  跨域基线 8→3（余 session→im_channel_sessions 已批准 legacy）；A7/租户清单同步收紧。
- **Task 12（`4532f126d`/`b778f531f`/`44379d783`）**：11 个非 Repository 直注 Mapper 全部改走所属域仓储
  （新增 SkillRepository、UserRepository 管理员方法、SessionRepository 客户活动/擦除、
  CustomAgentRepository 技能引用），DirectMapperInjection 基线清零；删除 `MemoryTxTemplate`，
  Memory 锁改由 `MemorySubjectLock` 发 `FOR UPDATE`、事务上移 `MemoryLockedOperations` Service 方法；
  新增 `MemoryTransactionTest`（多表回滚/锁持有到提交/并发租约单胜者/提交可见）。
- **Task 13（`fab7ab0d9`）**：164 个 XML statement/fragment 删除手写租户谓词与 SET 赋值，
  legacy 199→0（仅 10 条 B/D/系统维护批准例外）；删除 `TenantFilterGuard` 及两份测试，
  插件链改为（可选 TenantLine）→分页→全表防护→软删探测；`RAGAGENT_TENANT_FILTER_GUARD` 与
  分类脚本 F3 同步退役；PG 矩阵切 auto+RLS（IsolationIT 20 + AutoIT 8，含 storage XML 跨租户
  CRUD）；全量 verify **4719/0/0/1**。
- **Task 14（`HEAD`）**：删除 `scripts/check-mapper-annotations.py` 与 run-guards 条目（守卫 61 条）；
  更新 HANDOFF/方案/README 与 docs 17/18/19/22 的租户隔离口径。验收：`mvn -B clean verify`
  **4719/0/0/1**、`RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify` **40/0**、前端
  type-check + 858/858、schema/RLS/租户分类守卫全绿。

- **决策**：D1 按域渐进迁 PG（`scripts/baselines/pg-test-migration.json` 70 个候选用例，逐 Task 核定）；D2 沿用显式
  `deleted_at`（ADR 已回写蓝图 5.11-4）；D3 生产缺 `ragagent_tool` fail-closed、不回退主库。
- **机器基线**：注解 SQL **299** 条（朴素 grep 298 漏 `UserMapper#insertTenantless` 的全限定注解）；
  三份清单 `scripts/baselines/data-access-statement-coverage.json`、`scripts/baselines/sql-table-ownership.json`、
  `scripts/baselines/tenant-sql-exceptions.json` 为唯一基线，迁移一个域同步收紧一次。
- **新守卫**：`MapperSqlAnnotationsTest`（语句级，反射判定）、`DirectMapperInjectionTest`（12 个直注基线）、
  `JdbcTemplateWhitelistTest`（与 A7 共用白名单）、`TenantConditionManifestTest`（注解/XML/Repository/JDBC
  四路 + 探针）、`SqlTableOwnershipTest`（注解/JDBC/XML 表属主，23 条跨域基线）。
- **既有守卫续命**：`check-insert-id.py` 已扩到 `resources/mapper/**/*.xml`（含 `<include>` 展开）；
  不扩则注解 SQL 迁 XML 后主键写入守卫静默失明（探针已验证缺 id 会红）。
- **计划修正**：跨域 SQL 比方案 v2 多两处——`ImChannelMapper#listByTenantWithAgent`（→
  agentmanagement.custom_agents）与 `SessionMapper#selectImPlatform/countPaged/queryPaged`
  （→ channel.im_channel_sessions），Task 5 走属主域 api 解决。`UserMapper` 补入 Task 4。
- **ServiceImpl 精确清单（5）**：CustomAgent / VectorStore / WebSearchProvider / ChannelSession /
  McpToolApproval Repository；其余保持 Mapper 组合（复合主键、partial/软删/upsert/锁、多表或跨域）。

## 🚩 2026-11-28 交接更新（B14 已提交，B15 工程完成待提交；剩余人工校对与外部消费者迁移）

**当前状态**：分支 `v0.11.6`。B14 已提交（`d03d4e159`），**B15 工程部分已提交（`79173b53c`）**（94 文件：24 个枚举去 legacy、删 `ErrorCode`/`ErrorResponseCodeMapper`、14 个残余纯文案出口补码、资源 935 键 × 7 语种、完整性测试）。终态 verify **5453/0/0/2**（framework 194 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4437）· 守卫 **55/55** · 前端 **837/0 + type-check**。**剩余为非工程项**：七语种人工校对（当前为机器初稿）、仓外消费者迁移窗口、发版。

**本日已完成（错误码 i18n 分批实施，方案 [error-message-i18n-implementation-2026-11-27.md](plans/error-message-i18n-implementation-2026-11-27.md) v2，台账在其 §11.0）**：
- **B0** 基线冻结：1,172 创建点零漂移核销（`scripts/tools/error-i18n-inventory.py` + inventory.tsv + `--check` 守卫）、旧码消费清单（前端运行时分支仅 2005/2200/2201/2300/2400-2401 五组）、非 BizException 出口清单（Filter 26/SSE 14/后台落库 12/Validation 自定义 56）、七语种术语表、en-US 默认回落偏离已同步蓝图 5.6-3 与 roadmap 3.6-4；
- **B1** 基建：`DomainCode`/`CodeCache`（重复码/非法模块段启动 fail-fast）/`FrameworkCode`/`ErrorResponseCodeMapper`/AppError 6 参双轨/`ErrorMessageRenderer`/`ErrorLocaleResolver`（默认 en-US，关系统回落）；
- **B2** 边界接线 + customer 试点（2 码，信封逐字节不变验证）；
- **B3** 框架 13 点全迁 + GlobalExceptionHandler 全分支 + Validation 双语 + SSE Locale（虚拟线程闭包传参，无 ThreadLocal）+ 前端默认 en-US 对齐 + 81 金片审查式重录；
- **B4** auth 域全域清零：**AuthCode 67 + TenantCode 74（002）+ SystemCode 21（004）= 162 码**，资源 164 键 × 7 语种，~170 创建点迁移，auth 面金片零漂移（en 逐字保留原文）；
- **B4b 修正**：TenantCode 74 码的模块段误写为 020（与 model-runtime 预留段冲突），按蓝图改回 002（`1001002xxx`），资源键同步重命名；
- **B5** knowledge 管理/访问/FAQ：**KnowledgeCode 140 码（010）**，资源 304 键 × 7 语种，206 个创建点迁移（知识库/文档任务/文件夹/标签/批量守卫/FAQ 条目与导入/文件代理）；2200/2201、`AppError.validation` 的 1010 全部显式登记，金片 message-only 定向重录并逐文件语义 diff。
- **B6** knowledge 分块/Wiki/索引/存储：**KnowledgeCode 追加 65 码（0141-0205）+ WikiCode 27 码（模块 011）**，资源 304→396 键 × 7 语种，143 个创建点迁移（chunk 读写与访问守卫/编辑与回滚/生成问题/向量索引/摘要/本地与 provider 存储/配置解析/预览 + wiki 页面与文件夹/请求体/维护/图谱）；2400/2401/2402/2403 四码映射，`DuplicateKnowledgeException` 改收 `DomainCode`；knowledge 域 353 行基线 0 个非 `of`；金片 message-only 5 个 + 新增纵向契约测试 7 条。
- **B7** session 全域与 SSE 残口：**SessionCode 101 码（模块 018）**，资源 396→497 键 × 7 语种，154 个创建点迁移（会话/消息/产物/续传流/停止/steer/临时附件/QA 解析/标题/建议）；`SessionStopService` 的 `ofHttpStatus` 全退役、建议服务删英文子串分派、附件校验与管线诊断去文本化；金片 message-only 9 个 + 新增纵向契约测试 4 条。
- **B9** model-runtime 与 Agent 内部诊断：**ModelRuntimeCode 18 码（模块 020）**，71 个创建点全部迁移（25 厂商校验按场景归一、厂商名作参数；Remote API 出站/响应读取 10 码；provider body 只进日志）；Agent 内部注入 `ErrorMessageRenderer`（英文确定性渲染），工具结果不再出现 `code_<码>`；新增 `AgentErrorRenderingTest` 3 + `ModelRuntimeErrorI18nContractTest` 3。
- **B8** model / vectorstore / retrieval-engine：**ModelCode 41 + VectorStoreCode 14 + RetrievalCode 8**，资源 515→578 键 × 7 语种，85 个创建点迁移（模型 CRUD/凭据/调试 21 态/Ollama；向量库 CRUD/连接测试；多库检索与 2200/2201）；`MODEL_IN_USE` 2300、向量库校验 1010、2200/2201 全部保持；SSRF 指引改七语种模板；金片 message-only 5 个 + 新增 `ModelErrorI18nContractTest` 4。
- **B10** mcp：**McpCode 77 码（模块 014）**，资源 578→655 键 × 7 语种，110 个创建点迁移（服务 CRUD/连接测试/工具与资源；目录快照与 refresh OAuth 信号；OAuth 流程；审批决议两入口；逐工具策略；embed 解析）。`McpMetadataException` 工厂直接收码（kind 保留）；`mcpMetadataAppError` 八分支换码；控制器兜底 `rawMessage(e, renderer)` 升级为 en-US 渲染（带码异常 {0} 参数不透出派生 key）；OAuth required 专用文案与 RFC 9728 detail 保留；`McpTestResult` 载荷与 `McpServiceUrls` 协议文案按非信封出口排除；SSRF 金片 message-only 重录 1 个；新增 `McpErrorI18nContractTest` 5。
- **B11** datasource/channel/storage/websearch：**DataSourceCode 32 + ChannelCode 54 + StorageCode 24 + WebSearchCode 25 = 135 码**（模块 012/017/005/008），资源 655→790 键 × 7 语种，124 个基线创建点全部迁移（数据源 CRUD/连接/凭据/标签桥；embed 管理面与公开面/会话门/换票拒绝/IM CRUD/微信扫码；存储后端 CRUD/连接测试/SSRF/引用守卫/引擎面；websearch provider 配置/凭据/测试入口）。三个纯文案漏斗改携带业务码（`EmbedChannelSupport.plainError`、`ImChannelController.plain`、`EmbedError`）；`DataSourceException` 与 `ConnectorException` 子类补码/细节访问器；`ProviderConfigException` 携带码+参数且保留英文 `getMessage()` 供 200 测试载荷；`StorageBackendReadService` 注入 renderer 对 200 连通性结果显式 en-US 渲染；storage 引擎两处中文文案转英文默认（金片 message/details-only 重录 2 个）；新增 `DataSourceErrorI18nContractTest` 4 + `ChannelErrorI18nContractTest` 4。

- **B12** 其余域清零：**AgentManagementCode 29（013）+ InitializationCode 30（004，接 SystemCode 021 之后）+ MemoryCode 22（015）+ FavoriteCode 5（016）+ AuditCode 6（009）+ ConfigCode 4（004）= 96 码**，资源 790→886 键 × 7 语种，95 个基线创建点全部迁移（智能体 CRUD/建议问题 9 态/技能目录；初始化配置/模型连通性/文本关系提取；记忆 16 端点兜底 + 冲突/敏感/禁用；收藏；审计流；路由 workspace 校验）。`AgentConfigJson.validateSuggestions` 改返回 `SuggestionError(code,args)`；memory `fail(err, MemoryCode)` 漏斗；initialization 中文存量文案转英文默认（15 份金片 message/details-only 重录）；SSRF 指引改三参数七语种模板；新增 `AgentManagementErrorI18nContractTest` 4 + `MemoryErrorI18nContractTest` 3。

- **B13a** 非 BizException 出口（过滤器切片）：新增 `framework/web/error/StaticErrorRenderer`（Spring 装配唯一 renderer + 请求 Locale 解析器，供无 Handler 的出口复用）；`EmbedAuthFilter` 14 处 `{"error":...}` 直写改为按 `ChannelCode` 渲染（新增 6 码：channel_id/发布令牌/来源/限流/日限额/工作区不可用；复用 visitor/token/disabled/换票 4 码），金片逐字节未变；新增 `EmbedContractTest.filterErrorsRenderRequestLocale`（中文头/无头英文各一条真实 REST）。
- **B13b** 认证/路由/文件服务过滤器：新增 `AuthCode` 18 码（1001003068-085：路径/认证头/API Key/工作区/外部用户）与 `ConfigCode` 3 码（角色不足/系统管理员/无路由策略），`APIKeyGateResponses`、`WsAuthService`、`AuthFilter`、`APIKeyAuthChannel`、`RoutePolicyInterceptor`、`FileServeHttp`/`FileProxyService`/`FileProxyController`（`StorageCode` 9 码）全部改为业务码 + 请求 Locale 渲染，JSON 形态（单键 error / TENANT_REQUIRED 双键）逐字节不变；`ApiKeyAuthResult.Rejected` 改携带码与参数。
- **B13c** SSE 错误帧：`AgentEngine` 失败帧/终态帧统一走「带码才 wireText 渲染，无码保留最外层文案」；`SessionAgentQaService` 的裸 `e.getMessage()` 改用 `StaticErrorRenderer.wireTextEnglish`（该回退路径无请求 Locale）；`QaTurnExecutor` 维持 B3 的请求 Locale 渲染。IM 兜底文案与 provider 原始 ERROR 文本按第三方/协议面排除。
- **B13d** Validation 与残留扫描：56 处 Bean Validation 自定义中文文案统一转英文（`不能为空`→`must not be blank` 等固定句式），34 份金片 details 同步替换；`KnowledgeParseService` 落库中文「用户已取消解析」转英文（2 份金片重录）；全仓错误上下文中文残留扫描为 **0**，剩余中文集中在日志/连接器内容模板/IM 兜底/200 测试面板载荷（分桶登记在台账）。
- **B14** 对外十位码切换：`ErrorResponseCodeMapper.legacyCodeOf(DomainCode,status)` 直接返回 `code.code()`，`legacyCodeOf(int,status)` 对已登记业务码返回自身、未登记纯文案仍回落 HTTP 通用段；`RoutePolicyInterceptor` 的 403 信封改携带具体 `ConfigCode`（角色不足/系统管理员/无路由策略）；`TenantCreationService` 的 2005 直写改为 `TenantCode.CREATION_DISABLED`；前端五处旧码分支（2005/2200/2201/2300/2400/2401）换十位码；`Faq`/`KnowledgeSearchMove` 的 epoch 掩码排除 `code` 键。金片经 `-Dcontract.refresh=all` 由真实响应重录 **1130 份**，`scripts/tools/audit-golden-refresh.py` 语义审计通过（仅 code/掩码动态值）；`sys-info.json` 的 `dbVersion` 键移除经 `check-contract-sync --write` 签字；框架/检索/Agent/App 的内联旧码断言全部改钉业务码。

- **B15** 删旧设施与残余出口归位：24 个 `DomainCode` 枚举去掉 `legacyResponseCode` 字段与构造参数；删除 `ErrorCode`（30 常量）与 `ErrorResponseCodeMapper`；`AppError` 去掉 4 参纯文案构造与 9 个工厂，`BizException` 去掉 7 个工厂；14 个残余纯文案出口改业务码——System 设置未知 key/值非法（1001004068/069）、向量库必填字段/索引名/范围/knn/SSRF（1001007015-020）、必填字段列表（1001007021）、检索连接测试（1001021008，原文案作为 `{0}` 保留）；`TenantRbacException` 未登记 Kind 兜底改 `FrameworkCode`。新增 `DomainCodeMessagesTest`：全部注册码 × 七语种可渲染且非 key。资源 935 键 × 7 语种（新增 9 码）。

**下一步（唯一来源）**：**B15 收尾**——提交工程改动 → 七语种人工校对（默认英文与 zh-CN 优先，再 zh-HK/es/pt/ru/th）→ 外部消费者迁移窗口 → 发版。工程侧不得把机器初稿标记为人工校对完成。

### B14 交接（2026-11-28 已完成，未提交）

**结论**：不要再用「旧码+文案反推」批量改金片。同一句英文文案在不同端点对应不同新码（实证冲突表见下），反推必产生跨域误改；逐测试迭代每轮只暴露每个方法的第一个失败，长尾无法在单轮收口。

**B14-0（已完成，未提交）**：金片比对已统一到单一开关与单一入口。
- `GoldenContract`（`app/src/testFixtures`）持有唯一开关 `REFRESH`（`-Dcontract.refresh=true|all`），新增 `text(name)`（源文件读取 + 语义归一）与 `check(name[, mask], actual[, label])` 两个入口；重录写掩码后的实际响应原字节并打印 `REFRESH <name>`，比较侧两侧先语义归一、再同掩码、再 `deep`。
- 8 个自维护 `REFRESH_FIXTURES` 的类（Im/Embed/WebSearch/Storage/VectorStore/Wiki/Mcp/DataSource）全部改走共享开关；29 个契约测试类、约 460 处内联 `assertEquals(golden(...), raw(...))` 全部收口到 `GoldenContract.check`；24 个类里已无调用的本地 `golden()`/`GOLDEN_SEMANTIC_MAPPER` 一并删除；`OpenApiExportTest` 也改读 `GoldenContract.REFRESH`。
- 刷新演练（29 个类 + `-Dcontract.refresh=all`）：一次运行重写 **861** 份金片、309 条测试全绿，随后整批还原（演练未留改动）。
- 仍不可刷新的比对点（结构断言，非整包比较）：`KnowledgeQaContractTest` 的 `qa46d-*` 信封字段断言、`W5cFileProxyContractTest` 的 `.bin`/`.bin.headers`、`SystemContractTest`/`DataSourceHttpContractTest`/`KnowledgeOperationsContractTest` 的结构化读取——B14 需按落点 5 手工处理。
- **重录会规范化格式**：布局保留型 mask 写回原布局；mask 内部先 `ContractJson.semantic` 的类（TenantMember/DataSource/Memory/Mcp/Model/Wiki 等）写回单行排序 JSON。因此 B14 的"除 code 外零变化"审计必须按**语义 diff**（解析后比字段），不能按文本 diff。

**B14-1~B14-3（已完成）**：B14-1 已切映射、路由 403、租户创建 2005、前端五处与 epoch 掩码；B14-2 已由真实响应重录 1130 份金片，并用新增的 `scripts/tools/audit-golden-refresh.py` 做语义审计（只允许 `code` / 掩码动态值，message/details/事件结构不变），随后修正 15 个测试类的内联旧码断言；B14-3 全量 verify + 守卫 + 前端闸门全绿。
- **重录操作纪律**：先 `mvn -pl backend/app -am test-compile` 再 `mvn -pl backend/app surefire:test -Dtest='...' -Dcontract.refresh=all`。直接跑 `mvn test` 时若增量编译判定某个测试类无需重编，该类仍用旧的比较路径、不写金片（表现为「刷新后部分文件没变」）。
- 审计脚本必须按语义比较：重录会把 pretty-print 压成单行、把动态值写成占位符；文本 diff 不可用。

**已确认的落点（回退前已验证可编译/可运行）**：
1. `ErrorResponseCodeMapper.legacyCodeOf(DomainCode, status)` → 返回 `code.code()`；`legacyCodeOf(int, status)` 对已登记业务码返回十位码，未登记纯文案仍回落 HTTP 通用段。
2. 前端 5 处：`api/tenant/index.ts` 2005→`1001002061`；`KnowledgeBaseEditorModal.vue` 2200/2201→`1001010018/1001010019`；`KnowledgeBase.vue` 与 `hooks/useKnowledgeBase.ts` 2400/2401→`1001010204/1001010205`；`api/model/modelUsage.ts` 2300→`1001006013`。
3. `RoutePolicyInterceptor.forbiddenEnvelope` 当前写死 `ErrorCode.FORBIDDEN`（1002），B14 需改为携带具体 `ConfigCode`（角色不足/系统管理员/无路由策略），否则路由 403 仍是旧码。
4. `FaqContractTest` / `KnowledgeSearchMoveContractTest` 的 `epoch` 掩码会把 10 位码误掩成 `<epoch>`：正则需排除 `code` 键（`"((?!code")[A-Za-z_]+)":1\\d{9}` / `"...":(1\\d{9})` 两处）。

**已实证的跨端点冲突（按端点定码，不能用文案反推）**：

| 文案 | 端点/测试 | 正确新码 |
|---|---|---|
| `Invalid request parameters` | 框架校验 / 初始化 / 智能体 | 1001001011 / 1001004015 / 1001013004 |
| `password must be 8-32 characters…` | 注册与邀请 / 系统管理员重置 | 1001003014 / 1001003016 |
| `User not found` | 系统管理员接口（实际） | 1001003045（不是 1001004002） |
| `Invalid API key ID` | 系统管理员 API Key | 1001004006 |
| `workspace id must be a positive integer` | 租户成员 / 路由拦截 | 1001002019 / 1001004062 |
| `session not found` | channel / session | 1001017015 / 1001018003 |
| `knowledge base not found` | init / knowledge / datasource / audit | 1001004023 / 1001010002 / 1001012005 / 1001009001 |
| `invalid request body` | customer / storage / channel / session / model / mcp | 1001030001 / 1001005023 / 1001017003（或 002）/ 1001018033 / 1001007001 / 1001014015 族 |
| `Wiki page not found` / `wiki page not found` | 大写面 / 小写面 | 1001011004 / 1001011013 |
| 分块冲突 / 分块不存在 | chunk | 1001010144 / 1001010141 |
| 客户不存在 / FAQ 条目不存在 / 会话不存在 | customer / knowledge / session | 1001030002 / 1001010103 / 1001018003 |

**已知需同步的后端测试内联断言（回退前定位）**：
- 框架：`FrameworkCodeRenderTest`（wire 前缀与 `appError().code()`）、`GlobalExceptionHandlerLanguageTest`（分页 1001001022 / 405 1001001005）、`GlobalExceptionHandlerMethodNotAllowedTest`（`FrameworkCode.METHOD_NOT_ALLOWED.code()`）、`JsonBodiesTest`（1001001027）、`ValidationContractTest`（`FrameworkCode.VALIDATION.code()`）。
- 知识/wiki：`WikiHttpContractTest`（1001011004/1001011022/1001011023/1001010002/1001010005）、`WikiContractTest`、`WikiErrorMapperTest`（1001011012/1001011028）、`KnowledgeContractTest`（重复文档 1001010204）、`ChunkEditServiceTest`（1001010191）、`ChunkQuestionServiceTest`（1001010143）、`KnowledgeChunk/Knowledge ErrorI18nContractTest`（分块冲突 1001010144、FAQ 1001010103 的七语种内联）。
- 会话/其他：`SessionErrorI18nContractTest`（wire 前缀 1001018003）、`SessionStreamControllerTest`（1001018093）、`KnowledgeQaContractTest`（kse-unknown-kb 1001018060；qa46d 空 query 金片保持 1000 为插件记录体）、`McpContractTest`（1001014020）、`ModelRuntimeErrorI18nContractTest`（1001020001）、`HybridSearchServiceStoreGroupTest`（1001021002/1004/1005）、`StorageBackendContractTest`（1001005003/1001005007 等）。
- 多语种内联：`Session/Knowledge/KnowledgeChunk/CustomerAdmin ErrorI18nContractTest` 的 zh-HK/es/pt/ru/th `code` 断言需按消息逐条改（`分块已被…`→1001010144、`会话不存在`→1001018003、`FAQ 条目不存在`→1001010103、`客户不存在`→1001030002、请求体不合法→1001030001）。

**回退记录**：三次尝试均在本地修改后 `git checkout -- .` 还原，未产生提交；B13 收官后的两个文档提交（`49c2c175b`/`695ab9573`）不受影响。

**B4 实战坑位（新批必读，均已入账）**：
- ErrorCodeWiring 注册域枚举必须 **CodeCache + ErrorResponseCodeMapper 双行**——漏 Mapper 时全族回落 HTTP 语义码（B4b 被金片当场拦下）；
- MessageFormat 数字参数会加千分位（3600→"3,600"）——数值参数传 `String.valueOf`；
- **en 模板逐字保留原英文**（含 "tenant" 原词，如 LAST_OWNER 哨兵），术语表 workspace 约束只管新写文案；zh 面用工作区措辞；
- 多语种批量写资源后必跑结构测试（`AppMessagesStructureTest`）+ 单语断言——字段索引错位（en 串进 zh 文件）出过一次；
- 刷新金片前先看原文件信封形（`{error:{...}}` vs `{code,message,data}`），shape 键数变化会被契约同步守卫拦；
- 独立码在同端点旧对外码不同时必须拆码（密码策略：注册面 1010 / 管理面 1000 → 四个码）；
- `BizException.of(` 已纳入 inventory 扫描为迁移标记（form=of），每批收官重跑生成器对账；
- pending 留档：SystemAdminController settings 三处动态文案待 SystemSettingService 哨兵化。

**B5 实战坑位（新批必读）**：
- `DomainCode` 的模块段是 10 位码的**第 5-7 位**（`CodeCache.validate` 的 `substring(4,7)`）；写码时按「1+001+模块3位+序号3位」逐段拼，别照着相邻域的字符串前缀抄（TenantCode 曾整族错到 020）；
- `MessageFormat` 数字参数千分位第二次命中（标签 id 960999→"960,999"）——任何 Long/Integer 参数一律 `String.valueOf`；
- 同一句英文在不同端点大小写不同时按端点拆码（`Knowledge not found` 守卫面 vs `knowledge not found` 批量写面），否则金片会红；
- 金片重录用 `-Dcontract.refresh=true` 只覆盖走 `GoldenContract` 的类；内联 `assertEquals(golden(...), raw)` 的类（`KnowledgeOperationsContractTest`/`W5aSundryRoutesContractTest`）要手工改，且失败是**链式**的——改一个才会暴露下一个。

**B6 实战坑位（新批必读）**：
- 同文案按端点拆码的第二例：`chunk not found` 拆读面 404 / 写守卫 404 / 生成问题重生 400 三码，B5 的 `CHUNK_NOT_FOUND`(500) 只服务文件代理面——不要为了"复用"把 404/400 并回 500 码。
- 控制器 catch-all `internal(errText(e))` 若直接改稳定文案，会改掉金片钉住的服务诊断（`chunk content cannot be empty` / `only text chunks can be edited` / `adding images...`）；正解是先把源头 `IllegalStateException` 改成 `BizException` 业务码、让 `catch (BizException)` 透传，金片才保持逐字节。
- 413/504 不按 HTTP 回落（`ErrorResponseCodeMapper` 默认落到 1007）：2402/2403 必须 `CodeCache` + `ErrorResponseCodeMapper` 双行显式登记，否则预览码从 2402 变 1007。
- `MessageFormat` 单引号：无参模板传 null 不格式化，带参模板里的字面引号必须写 `''`；wiki 的 `mode must be 'overview' or 'ego'` 属无参安全，新增参数时要复查。
- 服务测试直接断言 `appError().message()` 的，迁移后改钉 `businessCode()`（`message` 已是派生 key）；金片只改 message、信封/码/HTTP 不动。
- `WikiErrorMapper` 的 sentinel 映射按异常类型；已带业务码的异常必须原样上抛，否则会被 500 覆盖。
- session 的 `TemporaryDocumentService`/`MessageSuggestionService` 原先把用户可操作的校验塞在 `IllegalArgumentException` 里、再由控制器按英文子串分派 HTTP——B7 起一律源头化业务码；新增同类校验不要再写 `message.contains(...)`。
- 停服/续传/steer 的测试常直接断言 `BizException.getMessage()` 含旧英文：迁移后改钉 `businessCode()`；金片比较用 `ContractJson.semantic`（键序无关），单行内联断言才需要关注键序。
- `AppError.ofHttpStatus` 是迁移期临时通道，B7 后 session 面清零；新代码只用 `BizException.of(DomainCode, http, args...)`。
- 业务码枚举的落点先过包环守卫：`ModelRuntimeCode` 必须放 `llm.api`（放 `modelruntime.api` 会让 `llm.provider → modelruntime.api` 形成 llm⇄modelruntime 环）；Agent 侧 `ErrorTexts` 放 `agent.tool`（放 `agent` 会与 `agent.tool` 成包级 SCC）。
- 底层引擎的 `appError().message()` 现在是派生 key：禁止再 `new RuntimeException(e.appError().message())` 摊平——已带业务码就原样上抛，或由边界 renderer 渲染。
- 日志守卫禁 `log.warn("...{}", e.getMessage())`：最后一个参数直接传异常对象。
- Provider 的 HTTP 状态与响应体只用于日志/多模态判定，不进用户 message；请求头/凭据永不进参数。
- 域校验走 `AppError.validation` 的旧对外码是 **1010**（不是 1000）：搬进业务码时 legacy 要按原值登记（向量库名称/tenant/引擎类型四码即例），否则金片当场红。
- 连接器（`ConnectorFailure`）给的是面向管理员的固定诊断，可原样保留；只有 `e.getMessage()` 承载原始 Java 异常时才收敛为稳定文案。
- 新包（`model.api` / `vectorstore.api` / `retrieval.api` 追加）要同步跑 `gen-arch-index.py`、`gen-module-map.py`、`gen-domain-index.py` 三件套。
- SSRF 文案统一用业务码模板（保留 `SSRF_WHITELIST_EXTRA` 指引），上游原因只进日志。

**B10 实战坑位（新批必读）**：
- 控制器 catch-all 的 `{0}` 参数对带码异常必须走 en-US 渲染（`rawMessage(e, renderer)`）——直接取 `appError().message()` 会把派生 key（`code_1001…`）透出给用户；renderer 由控制器构造注入（B9 ModelDebugController 先例），直接 new 控制器的测试要同步改构造签名。
- 金片钉住的多层拼接链（`mcp-tools.json` 的 controller 前缀 ← service 前缀 ← 协议诊断）：三层各建 `{0}` 模板，最底层 `McpException` 保持无码原文作参数，en 渲染链逐字节一致；契约测试直接断言嵌套渲染结果。
- 200 业务结果载荷（`McpTestResult.message`）与协议契约文案（`McpServiceUrls`）不是错误信封出口，保持英文直出并登记排除；inventory 的 `--check` 只认 `BizException.*` 调用形态，排除项自然消失。
- `McpMetadataException` 这类"kind 供 handler 重映射"的异常：工厂直接收码，handler 的映射分支同步换码；kind 判别测试改钉 `businessCode()`。

**B11 实战坑位（新批必读）**：
- **纯文案漏斗改码要连带全部调用点**：`EmbedChannelSupport.plainError` / `ImChannelController.plain` / `EmbedError` 的签名改为「业务码 + status + 参数」，公共控制器与 service 的每一处调用都要换码；只改漏斗本身会让金片当场红。
- **200 业务结果载荷里的异常文案要显式渲染**：`StorageBackendReadService` 的连通性结果 `{connected:false,error}` 取 `appError().message()`，带码后是派生 key；注入 `ErrorMessageRenderer` 按 `Locale.US` 渲染。同类先例：B10 的 `McpTestResult`。
- **provider 校验要兼顾 200 纯字符串测试载荷**：`ProviderConfigException` 同时携带码（信封用）与英文 `getMessage()`（test 端点 200 用），不要改成 `BizException` 直接把 key 透给测试端点。
- **中文存量文案转英文默认属于契约变更**：storage 引擎检查两处中文（message 与 details）已重录金片并逐文件确认只有文案变化，HTTP 状态与旧码不变。
- **新 `api` 包必须补 `package-info.java`**，并重跑 `gen-arch-index.py` / `gen-module-map.py` / `gen-domain-index.py`；控制器不得 import `..domain..`（C10）——映射助手放 `service`（如 `DataSourceErrors`）。
- `DataSourceException` 的 1 参构造要写成 `this(message, (DataSourceCode) null)`，否则与 `(String, Throwable)` 构造歧义。
- 文件行数红线：控制器加映射助手会越过 600 行，先抽类再跑闸门。

**B12 实战坑位（新批必读）**：
- **同一模块号跨枚举**：initialization/config 与 system 共用 004，序号必须接在 `SystemCode` 最大序号（021）之后，`CodeCache` 只校验模块段与数字唯一性，撞号在启动/测试时才会暴露。
- **校验函数返回字符串的漏斗**：`AgentConfigJson.validateSuggestions` 改为返回 `SuggestionError(code,args)`，两处调用点同步；保留原英文文案（金片 `ag-create-*` 逐字钉住），`{0}` 参数用 `String.valueOf` 防千分位。
- **`AppError.validation` 的 legacy 是 1010**：audit/config 的 workspace 校验保持 1010；`badRequest` 才是 1000（initialization 的 KB_HAS_FILES 即例）。
- **中文存量文案转英文默认要成批重录**：initialization 触及 15 份 `w5b-*` / `init-*` 金片，全部 message/details-only；重录前先看原文件键序（本次保持原键序）。
- **保留原始诊断时放进 details**：audit 的服务异常原本把 `db: connection refused` 放 message，迁移后 message 稳定、原文进 details，既满足测试的 `contains` 又保持可排障。



---

## 🚩 2026-12-03 V1 基线重建执行完成（v0.12.1，未推送）

**当前状态**：分支 `v0.12.1`，方案 [schema-baseline-v1-unification-2026-12-02.md](plans/schema-baseline-v1-unification-2026-12-02.md) Task 0~14 已执行（未推送）。`migrations/versioned` 只有一份新 `V1__baseline.sql`：57 张表一次建齐——51 个 `bigint` 代理键、6 个复合键、`models`/`skills` 主键 `bigint`（`models.code varchar(64)` 为稳定自然键）、48 个 `tenant_id bigint`、全部时间列 `timestamptz`、28 张软删表 `deleted_at`、57 表 RLS `ENABLE`+`FORCE`。Java 域内对象 ID 为 `Long`，HTTP/JSON/SSE/引擎/外部协议仍为十进制字符串（`IdCodec`）；`builtin-*` 内建键与 `models.code` 保留字符串。新 V1 不可原地升级，旧 dev 卷必须用 `scripts/dev/db-reset-dev.sh` 重建（详见 `deploy/db/README.md`）。

**Task 14 收尾**：`TestSchema` 全部代理键 `BIGINT PRIMARY KEY`（`passports`/`customers` 从 `varchar(36)` 改 `bigint`，`temporary_documents` 时间列改 `timestamptz`）；新增 `TestIds`（`next()`/`nextString()`）与 `framework.persistence.Ids`（service 层雪花 ID 门面，A17 维持零基线）；`check-schema-parity.py` 绿；OpenAPI 快照重录（ID 字段类型仍为 `string`，仅新增空串默认）；`agent-45b` 金片仅迁移 ID 字面量并更新 `.sha256`；架构 `module-package-map.md` 重生成。

**验证**：`mvn -B clean verify` **BUILD SUCCESS**（5548 tests / 0 failures / 0 errors / 2 skipped：model-runtime 远程 API 真连 1 + SchemaBaseline 待 PG IT；framework 240 · model-runtime 299 · retrieval-engine 155 · agent-engine 168 · app 4686）；`RAGAGENT_PG_IT=true mvn -Pit -pl backend/app verify` **BUILD SUCCESS**（surefire 4686 + failsafe 35，0 failures / 0 errors / 0 skipped；`SchemaBaselineContractTest` 在真实 PG 通过）；`cd frontend && npm run type-check && npm test` 通过；`bash scripts/run-guards.sh` 61/61 全绿。

**后续**：进入 [data-access-governance-2026-12-02.md](plans/data-access-governance-2026-12-02.md)（同一域顺序：ID 迁移 → 注解 SQL 迁 XML）。

---

## 🚩 2026-11-23 交接更新（历史，供回溯）

**当前状态**：分支 `v0.11.x`，tag `v0.11.2` 后 **21 个提交未推送**。终态 verify **4292/0/0 + 50 守卫全绿**；前端 **819 测试全绿 + type-check 0 错**。

**本日已完成**：WPQ 质量硬门批（安全头三件套 + Checkstyle 嵌套硬门 + 方法长度棘轮 150→80 + 参数数量棘轮）→ **W1** 统一路由策略拦截器（RbacInterceptor+APIKeyGate 合一 `config/route`，375+291 规则零改动，framework 去业务化）→ **W2** OpenAPI 快照门（300 路径/242 schema，drift 即红）→ **W3** VO id 口径收敛（9 个 VO + 前端 21 处三层收尾）→ **W4** 分布式锁统一端口（6 处自写 setIfAbsent 全迁移，token 比对 DEL 防误删）→ **W5** 前端类型生成（`frontend/packages/api-client` 自洽 + `api/generated.ts` 试点锚点）→ **W6 D2 量化拍板 C+**（无真实越权漏洞，guard/fail-open 维持现状，RLS 全量批挂起；系统通道显式化 3 类+guard+HANDOFF §11.1 #22）→ **fail-fast 闸门优化**（guards+spotless 前移 process-test-classes）→ **前端拆分预研**（console/widget 双应用方案）→ **C 端账号拍板 D21 独立体系** → **FS-S0 前端 workspace 化**（workspace root 就位、单一锁文件、api-client 纳入工作区）→ **FS-S1 抽 `@ragagent/request`**（axios 工厂 + 拦截器 + 信封解包，11 项易变来源构造注入，37 个消费点零改动）→ **FS-S2 抽 `@ragagent/shared-utils`**（storageKeys / activeI18n / api-base / embedBaseUrl 四件迁入包，子路径导出，33 文件 42 处导入改包名）→ **FS-S3 抽 `@ragagent/shared-i18n`**（两套文案 22 文件迁入包；console / embed 文案拆两个模块，保住挂件首屏）→ **FS-S4 抽 `@ragagent/shared-ui`**（PicturePreview / MessageTimestamp 两组件 + 两个纯工具下沉 shared-utils；跨包 `.vue` 解析链路打通）→ **S5 跳过**（实测 embed 侧 0 个 pinia store，无共享内容）→ **FS-S6a 应用主体移入 `apps/console`**（产物仍 frontend/dist，部署侧不动）→ **FS-S6b 抽 `@ragagent/shared-chat`**（187 文件共享聊天栈入包；测试守卫改双根读取）→ **FS-S6c 建 `apps/widget`**（挂件独立应用：embed.html + 24 文件 + 独立 vite/tsconfig，产物 `frontend/dist-widget`；public 与主题样式上提共享）→ **FS-S7 部署切换**（nginx 同服务两静态目录 + 本地容器冒烟）。

**下一步待办（按优先级，唯一来源）**：
1. **前端拆分收尾**：发版后做生产冒烟（console 主界面 + `/embed/:channelId` 挂件 + 宿主 iframe 嵌入），并核对首屏体积（挂件独立构建后入口块 549 kB，需用真实网络瀑布确认不比拆分前差）。
3. **C 端客户域（C1~C3 已完成，C4 已回退）**——方案：[c-end-customer-domain-2026-11-23.md](plans/c-end-customer-domain-2026-11-23.md)。剩余：**C5** 管理后台「客户管理」+ 端点级金片（带 `customerToken` 的 exchange / identify 尚未录金片）；**IM 绑定暂缓**（§6.1~6.3 保留调研与回退理由，重启勿重做评估）。
4. **存量 266 个手写类型按域渐进替换**（auth→knowledge→session，消费 packages/api-client 的生成类型）。

**挂起项（勿主动开工）**：Sa-Token 3-B（触发=C 端登录立项/多端会话管理需求）；JobRunr WP5（触发=多实例部署/api-worker 角色拆分）。

**RLS 已解挂（2026-11-26）**：结束 W6 C+ 挂起，按 [tenant-plugin-rls-remediation-2026-11-26.md](plans/tenant-plugin-rls-remediation-2026-11-26.md) 分批实施；PR 0 基线与分类守卫已完成（[基线](plans/tenant-plugin-rls-baseline-2026-11-26.md)），下一批为 PR 1 expand schema。

**新工作流（必知，效率关键）**：改代码先 `mvn -B process-test-classes`（**~75 秒静态面**：编译+50 守卫+格式检查）→ 局部改动 `mvn -pl app -am test -Dtest=XxxTest` → 全量 `mvn -B clean verify` 仅最终验收跑一次。原"verify 跑 4~5 分钟才发现守卫问题"的坑已通过 fail-fast 前移解决（详见 §8 前说明）。

**关键约束（本日踩过的坑）**：
- 全量闸门新顺序：validate(checkstyle) → generate-sources(javadoc) → 编译 → **process-test-classes(50 守卫+spotless)** → test(4292) → verify；
- 前端 id 口径：localStorage 存取**天然 string**（原 number 标注是假装的）；后端数值协议字段（lastActiveTenantId、user.tenantId）保持 number + 调用点显式 `Number()` 转换；
- Node strip-types（v26）不支持构造器参数属性语法（`constructor(public code)` 会炸，ApiError 必须显式字段声明）；
- 主码注释禁批次号引用（"W6 D2"这类被迁移代号守卫拦）；
- C 端账号按蓝图 D21 独立体系（不合并 users 加 kind，拍板见 WP3 文档）；
- `.gitignore` 已加全局 `node_modules/`（原 frontend/node_modules/ 路径锚定不匹配子目录包）。

---

## ⭐ 接手须知（5 分钟）

1. **开工顺序**：§0 目标与边界 → §5 批次表（唯一待办来源）→ §9 方法论 → §10 纪律 → 干活 → 回填 §12。
2. **基线核对**：先跑 §6 全量闸门，确认 `BUILD SUCCESSFUL` 与各模块测试条数（**numbers 守恒**；`framework`/`model-runtime`/`retrieval-engine`/`agent-engine`/`app` 任意一段缺失＝静默少跑）。
3. **待办与读数都会过期**：宣称"未完成"或据此动手前先实测（`git log` / 守卫 / 脚本输出）；**以守卫为准**。
4. **提交**：批次号 `(P#)`，写明验证方式；**推送等用户发话**（历史纪律，一字不改）。
5. **越界即停**：动前端、动数据库、改模块划分，三者任一都要先回来问。`contract` 与 `shared` 均已解散，不再是待办项。

## 0. 本次重构：目标、边界、阶段

**基线**：2026-11-19 的 `v0.11.x`，当时 7 模块、19 个业务域。**现状（2026-11-21）**：5 模块（`framework` / `model-runtime` / `retrieval-engine` / `agent-engine` / `app`），17 个业务域 + `config` 装配包。

**目标**：让业务域的目录与职责边界一眼可读，把"靠 Python 脚本维持的规则"改成"由 Java 测试表达"，为后续按域重写铺路。

**三条边界（越界即停）**：

1. **不动前端**：路由、请求/响应字段、错误码、SSE 帧格式全不变。
2. **不动数据库**：无 DDL、无迁移脚本、无表结构变更。
3. **不做模块改名**；`contract` 已于 2026-11-20 解散（并入 `framework/shared`），`shared` 解散按专项计划执行（见 §13）。

**阶段**：P0 基线 → P1 规则先行 → P2 纯包移动 → P3 类职责归位 → P4 `api` 语义与边界校验（见 §5）。

**当前状态（2026-11-21）**：**P0~P4 与 S1、S6 已完成**；7 模块 → **5 模块**（`domains`→`app`、`boot`→`app`、`contract` 解散）。P0 三份基线可复现；P1 两条棘轮在线（R-1 跨域直连 1 条 · R-2 注解 SQL 282）；P2 32 个 Adapter 迁入 `adapter/`；P3 回引 62 → 消 40 / 留 22；P4 跨域直连 2 → 1。**`shared` 已于 2026-11-22 清零**（153 个业务词汇全部归位：各域/引擎 `api` + `framework.{vocabulary,tenant}`）。全量条数以开工基线重测为准（旧口径 5257 已过期：`contract`/`platform`/`boot` 三个模块名都不存在了；S6 记录为 app 4220 · model-runtime 321 · retrieval-engine 286 · agent-engine 157）。守卫 **50/50**（2026-11-23 WPQ 批：+参数数量棘轮 +Checkstyle 嵌套硬门，方法长度棘轮收紧至 >80）。

**2026-11-23 追加**：WPQ+W1~W6+fail-fast 全部完成（见顶部 🚩 交接更新）。当前 verify **4292/0/0 + 50 守卫全绿**，前端 **819 测试全绿 + type-check 0 错**。新主线=前端拆分实施 S0~S7 + C 端域预研（D21 独立体系）+ 存量类型渐进替换；RLS 全量批/Sa-Token/JobRunr 挂起。

## 1. 仓库身份与分支

- 远程 `origin` = `https://github.com/pmbilly/ragagent.git`（公开）；主分支 `main` = `b419993ac`（2026-11-08）。
- 工作分支 `v0.11.x`（2026-11-08 自 `b419993ac` 切出）；本次重构在它上面继续。
- 网络：本机↔github 的 https 不稳；用 `git -c http.version=HTTP/1.1 push …` + 重试。
- 兼容边界：**系统未上线、无历史数据包袱、前端适配后端**（全线适用）。

## 2. 已定决策（勿再重新讨论）

**本次重构（2026-11-19 用户拍板）**：

1. **只做后端分包与目录结构**；不动前端、不动数据库。
2. ~~不做 contract 解散~~（已失效）：`contract` 已解散，不重开该讨论。
3. **不做蓝图 5.5 的包名对齐**（`entity` / `vo` / `bo` / `assembler`）。理由：`api/` 现装 `*Adapter`，与蓝图"对外契约"语义相反；`domain/` 混了实体、值对象、事件消费者。详见方案 §3。
4. **纯包移动（P2）与类职责归位（P3）分两批**，不混做：前者可批量 revert，后者碰行为。
5. **P3 按域推进**，一次一个域，该域测试与金片全绿才进下一个。
6. **验证不依赖浏览器录制**：以全量闸门 + 1,339 金片 + OpenAPI 快照 + Bean/端点清单 + 跨域引用清单为准。
7. 排除项：行级安全与租户插件、表结构重建、JobRunr、PGroonga、Sa-Token、MCP 官方 SDK 替换（与"不动库/不动前端"冲突，或属域重写范畴）。

**沿用（上一阶段已定，本次不改）**：

8. 保留分层单体；模块名 = 顶层包名；三个 runtime 平级、互不引用实现。
9. 域间只经契约（R10）：2026-11-21 起**同级 `api/dto` 也放行**（实现包 `service/repository/adapter/domain` 仍禁）；当前 16 条边 / 52 类 = ⓪ 14 条 + ③ 族内 2 条，① clearable 与 ② owner 均 0。
10. 线格式 1,339 金片逐字节不变；协议变更属产品决策、不夹带。
11. platform 不放业务形状（判据见 §4）。

## 3. 三条红线（本次不变）

1. **载体红线**：不得上提持久化实体（`@TableName`/TypeHandler/可变 setter）到 L1；`api` 包不放**内部件/持久化形状**；`platform` 不放**业务形状**（C8 守）。
2. **线格式红线**：金片签名 1,339 逐字节不变；确需变更 ⇒ 显式签字 + 前端确认（产品决策）。
3. **纪律红线**：**不刷新 baseline 掩盖违例**；**守卫必须能红**（新增/改守卫必配红态探针）；**闸门退出码显式取用**（任何 `| head` 不得代替）。

## 4. 两条判定标准（沿用，2026-10-16 拍板）

**`*/api`**：跨域词汇的落点（原 `contract` 的唯一性判据沿用）；零框架依赖（C1）；**每一个类都能回答"谁在跨域消费我"**（`gen-contract-consumers.py`）。跨模块形状的落点是各模块 `api` 与 `framework/web（SSE 出口四件）`（单包：拆兄弟包会成环）；`shared` 已不存在。

**platform**：只剩**技术适配**（框架、HTTP、存储、提示词、追踪、事件基建）；**任何业务形状出现即红灯**。

口径：
- 判定标准是**原则**，优先于方案 §8.1/§8.2 的枚举清单（方案原文："只公布跨模块确有消费者的 API/SPI"；"不为 DDD 完整编造空层"）。
- **跨域端口/视图面扩容 = 追认**（A③ 域间契约化的必然产物）；**platform 业务形状 = 归正**（中性化 / 归域 / 归引擎，见实施计划 v2 §1.2）。
- 验收工具：`check-contract-purity.py`（C1 导入根 + C3 框架形状全零；C2 构建依赖随 `contract` 消失停用）+ **C8**（platform 内 `*View/*Port/*Request/*Response/*Payload/*Facts` 命名红灯，例外须登记理由）。`shared` 解散后 C8 的 shared 豁免一并失效，永驻 platform 的词汇必须登记。

## 5. 批次计划（唯一待办来源）

| 批 | 内容 | 验收 | 状态 |
|---|---|---|---|
| **P0** | 三份只读基线：`scripts/generators/gen-package-baseline.py` 生成端点 / 装配面 / 跨域引用三份 JSON | 端点 397 · Mapper 45 · `@Configuration` 23 · 跨域边 11 · 可复现（`--check` 无变化） | ✅ 2026-11-19 |
| **P1** | 结构规则先行：新增 `PackageRestructureBoundaryTest`（R-1 跨域直连棘轮 2 条边 / R-2 注解 SQL 精确 282）+ 扫描名单核对（`@ConfigurationPropertiesScan` 11 包 / `@MapperScan` 通配 / 无 `@Aspect`） | R-1 与 R-2 均绿；`ArchitectureRulesTest` 22 条不受影响；守卫 49/49 | ✅ 2026-11-19 |
| **P2** | `api/` 里的 `*Adapter` 迁到 `adapter/`（32 个 / 11 域），纯移动不改逻辑；8 个无 `api/` 的域跳过。顺序见方案 §4.2 | 每域：编译 + 定向测试（clean 后确认条数）+ 三份快照 diff 为空 | ✅ 完成（11/11，2026-11-19） |
| **P3** | 类职责归位：`*Ops`(50) / `*Support`(21) / `*Wiring`(13) 合并回 service | 该域定向测试 + 金片 + 全量闸门 | ✅ 2026-11-19（回引 62 → 消 40 / 留 22，见 §12） |
| **P4** | `api/` 语义纠正（P2 已做）+ 域间边界校验 | 跨域直连 2 → 1；余 1 条已论证并写明后续归属 | ✅ 2026-11-19 |

### 5.0 新主线（2026-11-23 起，唯一待办来源）

| 批 | 内容 | 方案文档 | 状态 |
|---|---|---|---|
| **SB-V1** | **新 V1 基线重建与主键/时间/软删统一**：57 表单一 V1；代理键 `bigint`（雪花 `ASSIGN_ID`）、`models.code` 稳定自然键、`timestamptz`、28 表软删、RLS 随 V1；Task 7~12 按域迁移 Java 对象 ID 为 `Long`，Task 13 统一 JSON/引擎边界为数字字符串，Task 14 收口 TestSchema/全量测试/契约/文档 | [schema-baseline-v1-unification-2026-12-02.md](plans/schema-baseline-v1-unification-2026-12-02.md) | ✅ 2026-12-03（未推送；见 2026-12-03 交接更新） |
| **EI-B5~B15** | **错误码 i18n 逐域迁移**：B5 knowledge 管理/访问/FAQ（206 点）→ B6 分块/wiki/索引/存储（剩余 ~147 点）→ B7 session 154 → B8 model/vectorstore/retrieval → B9 model-runtime/Agent 内部 → B10 mcp 110 → B11 datasource/channel/storage/websearch 124 → B12 其余清零 95 → B13 非 BizException 出口（Filter 26/SSE 14/后台 12/Validation 56，清单见 baseline/error-outlets.md）→ B14 对外十位码统一切换（前后端同批+金片 676 文件）→ B15 删旧设施+人工校对。**B0~B13 已收官**（基线核销 + 基建 + auth 162 码 + knowledge 140 码 + 分块/wiki 92 码 + session 101 码 + model-runtime 18 码 + model/vector/retrieval 63 码 + mcp 77 码 + datasource/channel/storage/websearch 135 码 + 其余六域 96 码） | [error-message-i18n-implementation-2026-11-27.md](plans/error-message-i18n-implementation-2026-11-27.md)（方案+台账 §11.0）· [error-i18n-baseline/](plans/error-i18n-baseline/)（清单/账本/术语表） | **B0~B15 工程完成 ✅ 2026-11-28**（B14 `d03d4e159` / B15 `79173b53c` 已提交；人工校对与外部迁移未完成） |
| **FS-S0** | 前端 workspace 化（根 package.json `workspaces:["apps/*","packages/*"]` + 锁文件重算，独立提交可回滚） | [frontend-split-prework-2026-11-23.md](plans/frontend-split-prework-2026-11-23.md) §3 | ✅ 2026-11-23 |
| **FS-S1~S5** | 抽 packages（request → shared-utils → shared-i18n → shared-ui → shared-stores），每步两应用 type-check+构建+测试双锚 | 同上 §3 | S1 ✅ · S2 ✅ · S3 ✅ · S4 ✅；**S5 跳过**（无共享 store）；**S6a/S6b/S6c ✅ · S7 ✅** 2026-11-23（前端拆分 S0~S7 全部完成，剩发版冒烟） |
| **FS-S6** | 建 apps/console + apps/widget | 同上 §3 | 待开工 |
| **C4 回退** | 2026-11-24 | **C 端 IM 绑定整体回退**：已提交的 C4a（`customer_im_bindings` 表 + 实体 + 仓储）、C4b-1（`customer_binding_codes` + 绑定码/绑定服务）、C4b-2a（挂件侧 `binding-code` 端点 + 契约端口 + 路由）三个提交，加上工作区的 C4b-2b（IM 侧 `/bind` + 主体切换 + `IncomingMessage.customerId`）全部回退到 C3（`3531f664c`），迁移文件回到 V1~V5、表数 57。理由：① `/bind` 要求用户切到 IM 手打 8 位码，体验不达预期；② 扫码方案只能覆盖微信/企微/飞书/钉钉，Slack/Telegram/Mattermost/QQ 无用户级扫码授权，做出来是两套割裂体验；③ 微信现扫码是「登录 bot」语义（confirmed 写回 `botToken`），复用会覆盖正在服务的渠道凭据；④ `C4c` 实测无迁移对象。**保留**：方案 §6.1~6.3 的完整调研（扫码能力矩阵、渠道↔bot 1:1 实测、与 console 绑定流程的复用边界、绑定冲突不转移语义） | 回退后 `check-schema-parity` 绿（55 迁移表 / 57 测试表）· `mvn -B process-test-classes` **BUILD SUCCESS**（51 守卫）· `DataSourceRepositoryTest` + 渠道测试 **30/30** · 工作区干净 |
| **C3** | 2026-11-24 | **记忆主体落地与隔离守卫**：主体切换零代码——`MemoryScopes.resolve()` 从 `TenantContext` 主体推导 `type:id`，`CUSTOMER` 直接产出 `customer:<id>`（与 `web_user:` / `im_user:` / `embed_visitor:` 同构）；新增 `MemoryCustomerSubjectTest`（客户主体 / 匿名访客 / 去空白与空 id 三种形态）钉住该推导；新增守卫脚本 `scripts/checks/check-customer-memory-isolation.py`：M1 客户域不得 import 记忆域、M2 记忆域不得 import 客户域、M3 客户域控制器不得映射含 `memory` 的路由，接入 `run-guards.sh`，三条各做红态探针实测可红 | `MemoryCustomerSubjectTest` **3/3** · `mvn -B process-test-classes` **BUILD SUCCESS**（51 守卫，含新守卫）· 红态探针：M1 与 M3 分别变红后还原、守卫复绿 |
| **C2b-2** | 2026-11-24 | **客户身份进入 embed 会话**：`EmbedTokenStore` 值改为 `{渠道, 客户}`（`channelId|customerId`，旧键单段仍可解析）；`POST /api/v1/embed/{id}/exchange` 增加可选 body `{customerToken}`（验签通过则绑定客户，失败静默降级匿名，响应形状不变）；新增 `POST /api/v1/embed/{id}/identify`（需现有会话令牌 + 宿主令牌，返回新令牌与 customerId）；`CustomerAccountService`（passport→customer 归一，唯一键冲突回读）+ `customer.api.CustomerAccountPort` 契约端口（跨能力种类只走 api 包，guard 实测拦截过一次直连）；过滤器按会话绑定把主体设为 `PrincipalTypes.CUSTOMER`（记忆挂 `customer:<id>`） | 渠道契约测试 **5/5**（匿名路径金片零变化）· 新增单测 **10/10** · `mvn -B process-test-classes` 绿（50 守卫）· OpenAPI 快照与 port-map 重生成 |
| **C2b-1** | 2026-11-24 | **SSO 密钥与令牌校验器**：`SsoCustomerToken`（`payload.signature`，HMAC-SHA256(channelId.payload)，当前+上一把密钥双候选、常量时间比较、`iat` ±300s 时间窗、失败返回空由调用方降级匿名）；`POST /api/v1/embed-channels/{id}/rotate-sso-secret`（当前密钥降级为 prev，返回一次性明文 `{ssoSecret}`，列表/详情永不含密钥）；RBAC 与 API Key 两张路由策略表同步登记；`ChannelAuthModes` 抽出认证模式常量与归一化（回落 anonymous），把 `EmbedChannelService` 控制在基线 +30 行内 | 单测 **7/7**（轮换窗口/篡改/过期/异渠道/畸形）；`mvn -B process-test-classes` 绿（50 守卫）；OpenAPI 快照重录；`check-route-policy` 386 路由无缺口 |
| **C2a** | 2026-11-24 | **渠道认证模式的契约面**：V5 迁移给 `embed_channels` 加 `auth_mode`（默认 anonymous）/`sso_secret`/`sso_secret_prev`（两把并存支持轮换）；响应行新增 `authMode` 与 `hasSsoSecret`（`@JsonPropertyOrder` 键序钉死，secret 本身 `@JsonIgnore` 不出 JSON）；公开配置 `/embed/{id}/config` 增 `authMode`；创建/更新请求接受 `authMode`（不在支持清单内回落 anonymous，与 headerTitleMode 同口径）。**契约同步**：11 份金片补键并重新签字（响应 +2 键、配置 +1 键），OpenAPI 快照重录，前端 `AuthMode` 类型同步 | `mvn -B process-test-classes` 绿（50 守卫）· 渠道包 + OpenAPI **6/6** · 前端 type-check 0 错 · 前端 **837/837** · 金片签字 1339 份（变更 11 份） |
| **C1** | 2026-11-24 | **C 端两表落库**：`migrations/versioned/V4__customer_accounts.sql` 建 `passports`（kind+identifier 唯一，未软删行）与 `customers`（tenant_id+passport_id 唯一、tenant+status 列表索引）；实体与仓储入 `com.ragagent.customer`（`Passport`/`Customer` + 两个 `@Mapper`，查询显式带 `deleted_at IS NULL` 与 `tenant_id`）；`TestSchema` 同步两表与清理；域登记进 `capability-kinds.json`（`control`）并补齐 package-info 四要素。**顺带修复前端拆分后的守卫锚点**（S6 时只跑了前端闸门，后端守卫残留红）：`gen-domain-index.py` 的前端路径改多根（apps/console + apps/widget + packages/*/src）、`check-tool-registry.py` 的 `tool-capabilities.ts` 改多锚，三份架构索引文档重新生成 | 表数 **55→57** · `check-schema-parity` 绿 · H2 建表实测（`DataSourceRepositoryTest` **25/25**）· `mvn -B process-test-classes` **BUILD SUCCESS**（50 守卫全绿） |
| **C-拍板 3** | 2026-11-24 | **入口与登录模式两问定稿**：① 客户管理放 **设置 → 工作区 → 成员管理之后**（`/platform/settings?section=customers`，可见性同 members，不新增顶级侧栏项）；② 登录模式做成**渠道级配置** `authMode`（anonymous / upgradeable / required）+ `ssoSecret`（两把可轮换），**不新增嵌入式代码 tab**——现有 `secure` tab 就是宿主后端换票，`exchange` 加可选 `customerToken`、另加 `identify` 用于匿名升级；`required` 时 iframe/widget 两个 tab 置灰 | 文档更新（方案新增 §3.0、§4.2 补「与 secure 换票的关系」、§7 补入口位置、§9 C2/C5 收敛） |
| **C-拍板 2** | 2026-11-24 | **C 端三项拍板 + 管理面清单**：① 一期只做**宿主 SSO 回填**（宿主后端用渠道密钥签发短期 token，`identify` 端点验签+防重放；失败降级匿名不报错；身份归一到 `passport(kind=host_sso, identifier="{tenantId}:{sub}")`）；② 删除 customer **同步硬删记忆**（会话/消息默认保留，可选一并删；删后同一宿主用户新建 customer）；③ **不做**客服排障通道；④ 新增「用户管理（客户管理）」菜单，功能限定为账号与统计维度（列表/详情/禁用/配额/IM 绑定/删除/批量/审计），明确不含记忆与会话内容读取 | 文档更新（方案 §4.2 新增、§7 重写、§10 拍板落定、§9 批次 C2/C5 收敛） |
| **C-方案** | 2026-11-23 | **C 端客户域方案落盘**（docs-only）：passport（全局身份，不挂租户/RLS）+ customer（租户内客户，挂 RLS）+ customer_im_binding（IM 绑定）三表；记忆主体新增 `customer:<customerId>`，落地只动 `MemoryScopes.storageId(principal)` 与前缀常量（实测该方法是记忆主体的唯一推导入口）；「宿主不可读客户私人记忆」用「没有入口」实现（记忆读接口不接受外部 subjectId + 客户管理面不提供记忆读取端点 + 源码守卫）；分批 C0~C5（方案 → 两表 DDL/RLS → 代客登录与 Embed token 升级 → 记忆主体切换 → IM 绑定迁移 → 管理面） | 无代码改动 · 文档 1 新增 1 索引更新 |
| **FS-S7** | 部署切换（先同 nginx 两静态目录）+ 生产冒烟（console 主界面 + /embed/:channelId 挂件） | 同上 §3/§8 | 待开工 |
| **C-END** | C 端域预研：按蓝图 D21 独立体系写完整方案（passport+customer 两表、widget 代客登录、IM 绑定、宿主不可读客户私人记忆） | WP3 文档「C 端账号体系拍板」节 | ✅ 2026-11-23（方案 + 三轮拍板） |
| **C1** | passport + customer 两表 DDL + 实体 + 仓储（域登记 `control`；RLS 随全量批） | 方案 §9 | ✅ 2026-11-24 |
| **C2a** | 渠道 `authMode`/`ssoSecret` 两列 + 契约面（响应两字段、公开配置、请求字段、金片签字、OpenAPI 快照） | 方案 §3.0/§9 | ✅ 2026-11-24 |
| **C2b-1** | SSO 密钥生命周期（rotate-sso-secret + 一次性明文响应）+ 客户令牌校验器（HMAC/时间窗/轮换双密钥） | 方案 §4.2/§9 | ✅ 2026-11-24 |
| **C2b-2** | `exchange` 带 `customerToken` + `identify` 升级 + 会话绑定客户 + 主体 `CUSTOMER` | 方案 §4.1/§9 | ✅ 2026-11-24 |
| **C3** | 记忆主体切换 + 客户/记忆隔离守卫（M1/M2/M3） | 方案 §5/§9 | ✅ 2026-11-24 |
| ~~C4~~ | C 端 IM 绑定（绑定表 / 绑定码 / 挂件端点 / IM 侧 `/bind` 与主体切换） | 方案 §6/§9 | ⏸ **已回退** 2026-11-24 |
| **C5a** | 2026-11-24 | **客户管理面后端 API**：`GET /api/v1/customers`（page/size/status，单页上限 100）、`GET/PUT /api/v1/customers/{id}`（展示名 / 配额 / 启停）；标识只回显尾部 4 位（`CustomerAdminService.mask`）；服务只到账号维度，**无任何记忆/会话读取端点**；路由规则按域拆到 `CustomerAdminRoutePolicies`（避免 `RbacRoutePolicies` 越过 600 行棘轮），并把 `check-route-policy.py` 的规则来源扩成「主策略类 + 同目录按域拆分的 `*RoutePolicies.java`」 | 脱敏单测 **2/2** · `mvn -B process-test-classes` **BUILD SUCCESS**（51 守卫）· 路由 **390 条 / 378 规则**无缺口 · 渠道 + OpenAPI 回归 **6/6** · OpenAPI 快照重录 · README 控制器计数 51→52 |
| **C5b** | 2026-11-24 | **前端客户管理分区**：API 客户端 `packages/shared-chat/src/api/customer-admin`（列表/详情/更新/删除）；面板 `apps/console/src/views/settings/TenantCustomers.vue`（检索、状态筛选、启停 switch、配额与显示名编辑、删除二次确认并提示同步清记忆、计数提示）；设置页登记 `customers` 分区（navItems + workspace 分组 + `SETTINGS_SECTION_MIN_ROLE.customers = admin`）；7 个语言包各补 21 个 `customerAdmin.*` 键 | 根测试 **837/837** · type-check 0 错 · console build 绿 · `check-fe-contract-keys` 基线 49 无新增 · `settingsNavGroups` 与 `localeKeyAudit` 守卫均通过 |
| **C5c** | 2026-11-24 | **删除客户与记忆硬删**：`DELETE /api/v1/customers/{id}` → 先擦记忆（`CustomerMemoryErasurePort` 实现于 `memory.adapter`：条目 → 向量 → 主题 → 文档亲和度 → 主体行），再软删客户；擦除抛错则客户保留可重试；隔离守卫 M2 由「记忆域不得 import 客户域」放宽为「仅允许 `customer.api`」，docstring 写明理由，红态探针实测：记忆域 import `customer.service` 立即变红、还原复绿。另修 `MemorySubjectMapper`/`MemoryItemEmbeddingMapper` 缺的按主体删除语句 | 记忆 + 客户测试 **187/187** · `mvn -B process-test-classes` **BUILD SUCCESS**（51 守卫）· 隔离守卫红态探针通过 · OpenAPI 快照重录 · 路由 391 条无缺口 |
| **C5a** | 客户管理面后端 API（列表/详情/启停/配额） | 方案 §7/§9 | ✅ 2026-11-24 |
| **C5b** | 客户管理面前端分区 | 方案 §7 | ✅ 2026-11-24 |
| **C5c** | 删除客户 + 记忆硬删 | 方案 §5/§9 | ✅ 2026-11-24 |
| **TYPE-xxx** | 存量 266 个手写类型按域渐进替换（auth→knowledge→session），消费 packages/api-client 生成类型 | W5 文档 §0 渐进策略 | 待开工 |
| **RLS-PR0** | 2026-11-26 | **租户插件 + RLS 基线与分类守卫**（方案 [tenant-plugin-rls-remediation-2026-11-26.md](plans/tenant-plugin-rls-remediation-2026-11-26.md) §12 PR 0）：57 表分类单一事实源 `scripts/baselines/tenant-table-classification.json`（A 48 · B 4 · C 1 · D 4，5 张待加列）；新增 `scripts/checks/check-tenant-table-classification.py` 三方对账（迁移覆盖 / 列一致 / 与 `TenantFilterGuard.TENANT_TABLES` 双向棘轮）并接入守卫入口；`customers` 补进探测注册表（47→48）+ 定向测试；Mapper 方法级 `tenant_id` 清单 201 条落盘基线文档 | 守卫 **54/54 绿**（F1~F3 四项红态探针实测可红）· `TenantFilterGuardTest` **7/7** · 全量 `mvn -B clean verify` **5316/0/2**（framework 145 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4354）· 金片 1366 未动 |
| **RLS-PR1** | 2026-11-26 | **expand schema + 写入路径填值**：`V11__tenant_columns_expand.sql` 给 embeddings/messages/knowledge_processing_spans/knowledge_tag_relations/resource_access_grants 加可空 `tenant_id` + 6 个 `(tenant_id, 业务键)` 索引；embeddings 按 ctid 每批 10000 行回填、其余按父键，NULL/跨租户关联即 `RAISE EXCEPTION` 中止；写入收口为「VectorStoreService 按 KB 集合取归属（同批跨租户即拒）/ MessageService 从 session 复制 / SpanTracker 句柄携带 / 标签批量服务传父行 tenant / 资源 grant 取 StoredResource.tenantId」；H2 `TestSchema` 同步 5 列，分类 JSON 状态改 present | 临时真 PG 库跑 V1~V11：回填 5 表全 910001、6 索引齐、跨租户 tag 关联探针中止并输出「1 行父子租户冲突」（库已清理）· 定向测试 **46/46**（PgVectorEngine 8 · MessageRepository 21 · SpanRepository 9 · StorageWriteFace 7 · TagRelationTenant 1）· 守卫 **54/54** · 全量 verify **5320/0/2**（app 4358）· 金片 1366 未动 |
| **RLS-PR2** | 2026-11-26 | **数据库身份绑定 + 系统通道**：`TenantAwareDataSource`（PG 借出绑定 `app.tenant_id`、归还清理并回读校验、失败 abort 物理连接、事务内重绑）+ `TenantDatabaseScope`（NORMAL/SYSTEM，0/负数归一空串）+ `TenantSystemScope`（嵌套快照恢复）+ `@IgnoreTenant` 切面（优先级高于事务）+ `scripts/baselines/system-channels.json` 与 `SystemChannelRegistryTest`（44 个用途逐条比对）；首批通道：D 类四表仓储（users/auth_tokens/passports/system_settings）、API Key 按 hash/平台管理、跨空间成员与邀请读取、capability token 定位 resource、数据源/同步日志全局发现、启动恢复与超时清理、内置模型 reconciler；API Key last-used 改为「租户 Key 携 key.tenantId、平台 Key 才走 system」 | 定向 **36/36**（框架 10 + 应用 26，含切面/清单/假 JDBC 绑定与清理探针）· 全量 verify **5335/0/2**（framework 155 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4363）· 守卫 **54/54** · H2 下 DataSource 显式直通，真 PG 隔离证据留 PR 3 |
| **RLS-PR3** | 2026-11-26 | **角色 + FORCE RLS + 策略**：`V12__tenant_rls_roles_and_policies.sql` 建 owner/app/tool 三角色（NOLOGIN、NOSUPERUSER、NOBYPASSRLS）、两个 SECURITY INVOKER 策略函数、57 表 ENABLE+FORCE（A/C=tenant_isolation · B=四条目录策略 · D=system_only）、五列 NOT NULL（仍有 NULL 即中止）、app 全表 DML/序列与 tool 只读三表授权；配置拆 `DB_APP_USER/DB_OWNER_USER`（Flyway 走 owner）；启动断言：app/tool 账号必须非超级用户/非绕过/非表属主，其它账号只告警；新增 `scripts/checks/check-tenant-rls-policies.py`（R1~R5，四项红态探针实测可红）与真 PG `TenantRlsPolicyPostgresTest`（临时库跑 V1~V12，`SET ROLE` 切 app/tool/owner，不分跳过） | 真 PG 矩阵 **6/6**（A/B 类读写删越权、D 类与空上下文、tool 无 system/不可写、owner FORCE、五列 NOT NULL）· 临时库脚本 22 项全 PASS · 守卫 **55/55** · 全量 verify **5341/0/2**（framework 155 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4369）· 金片 1366 未动 |
| **RLS-PR4** | 2026-11-26 | **TenantLine 共存（默认 off）**：`TenantLineInterceptor`（system 作用域对读写都跳过；语句上下文供共享目录判断）+ `TenantLineSqlHandler`（缺上下文/0/负数抛错；D 类与 tenants 不注入；B 类只有 8 条 `SharedCatalogStatements` 跳过等值注入；INSERT 已含 tenant_id 不重复加列）+ 插件链首位装配（`ragagent.persistence.tenant-line=off\|auto`）；解析失败 fail-loud。**未开启**：默认 off，各域删完重复条件（PR 5+）前不打开，避免后台/调度缺上下文直接炸 | 渲染矩阵 **10/10**（SELECT/COUNT/JOIN 别名/UNION/CTE/INSERT 缺列与已含列/UPDATE/DELETE/D 类/共享目录/system/缺上下文/解析失败）· 装配顺序双档测试 · 守卫 **55/55** · 全量 verify **5351/0/2**（framework 165 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4369）· 金片 1366 未动 |
| **RLS-PR4.5** | 2026-11-26 | **TenantLine 启用前置**：补齐启动/调度系统通道——IM 渠道拉起按渠道租户作用域（发现走 `listEnabled` 系统通道）、wiki 重放「跨租户发现 + 按 KB 租户入队」、过期临时附件「跨租户扫描 + 按行租户删除」；新增 3 条用途（共 47 条）；主配置默认 `tenant-line: auto`，测试 profile 显式 `"off"`（H2 不模拟）；新增 `TenantLineStartupSmokeTest`（auto 档完整上下文 + 插件链首位）。**修真实缺陷**：YAML 未加引号的 `off` 被解析成布尔 false，旧判断 `!= off` 会把插件误开——现只认字面量 `auto`，配置值统一加引号 | 启动冒烟 1/1 · 契约/仓储抽样 30/30 · 全量 verify **5352/0/2**（framework 165 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4370）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5a** | 2026-11-26 | **PR 5 验证底座**：`TenantLinePostgresCoexistenceTest`——完整 Spring 上下文（Flyway 全链 + `tenant-line=auto` + 租户感知 DataSource）跑在独立临时 PG 库，用 `KnowledgeBaseRepository` 验证 A/B 隔离；**修共存缺陷**：system 作用域内 TenantFilterGuard 不再探测（系统通道 SQL 本就不带租户谓词，原逻辑会让内置模型 reconciler 直接炸）并补守卫用例 | 共存测试 **2/2** · `TenantFilterGuardTest` **8/8** · 全量 verify **5355/0/2**（framework 165 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-1** | 2026-11-26 | **knowledge 第一刀**：`KnowledgeBaseRepository.listByTenant(long)` → `listAll()`（删 `eq(tenant_id)` 与冗余参数），调用点 `KnowledgeCloneService` / `KnowledgeSearchService` 与 PG 用例同步；租户范围改由 TenantLine + RLS 承担，`deleted_at`/type/名字等业务条件保留 | 定向 **35/35**（PG 共存 + 搜索/克隆契约）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-2** | 2026-11-26 | **knowledge 第二刀**：`KnowledgeBaseRepository.findById(long, String)` → `findById(String)`（删 `eq(tenant_id)` 与租户参数），10 处调用点同步改；PG 共存用例的「按他租户 id 查为空」现在真正由 TenantLine 注入保证；测试 profile 的 `tenant-filter-guard` 降为 `alert`（H2 不模拟插件，生产仍 enforce） | 定向 **261/261**（knowledge 全家 + 共存）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-3** | 2026-11-26 | **knowledge 第三刀（加速批）**：`KnowledgeBaseRepository.listActiveByTenant(long)` → `listActive()`、`listMoveTargets(long,…)` → `listMoveTargets(…)`——删 3 处 `eq(tenant_id)` 与租户参数，`KnowledgeBaseService` 三处调用同步；非临时/type/embedding/exclude 等业务条件保留 | 定向 **207/207**（knowledge 全家 + PG 共存）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-4** | 2026-11-26 | **knowledge 第四刀**：`KnowledgeRepository.findById(long, String)` → `findById(String)`（删 `eq(tenant_id)` 与租户参数），14 个主码文件 + 1 个测试共 28 处调用点同步；`DocumentParser` 门面同形收口 | 定向 **261/261**（knowledge 全家 + PG 共存）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-5** | 2026-11-26 | **ChunkRepository 批量收口**：`listActiveByKnowledgeId` / `listTextChunks` / `findByIdOrNull` / `listChunksByKnowledgeId` 去掉 `eq(tenant_id)` 与租户参数，17 处调用点同步；`deleteChunksByTagId`、`listChunksByParentIDs` 暂缓——前者 SQL 用 tenantId 做 tag pluck、后者跨 `ChunkFaqReadPort` 接口（需与 session 侧一起改） | 定向 **367/367**（chunk/knowledge 全家 + PG 共存）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-6** | 2026-11-26 | **FAQ chunk 仓储整批收口**：`FaqChunkRepository` 7 个方法（`getChunkBySeqId` / `listChunksBySeqId` / `listAllFAQChunks*` / `updateChunkFlagsBatch` / `updateChunkFieldsByTagId`）删 9 处 `eq(tenant_id)` 与租户参数，10 处调用点同步；参数棘轮基线随签名收紧（85→84） | 定向（FAQ 全家 + knowledge + PG 共存）全绿 · 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-7** | 2026-11-26 | **Chunk 仓储整批收口**：`ChunkRepository` 13 个方法去 `eq(tenant_id)` 与租户参数（`deleteScoped`/`getChunkById`/`listChunksById`/`findChunks`/`listChunkByParentId(s)`/`listChunkRevisions`/`getChunkRevision`/`deleteChunk(s)`/`deleteChunksByTagId`/`deleteChunksByKnowledgeId`/`deleteByKnowledgeList`），`ChunkMapper.selectIdsByTag` 去租户条件；三个跨域端口（`ChunkQueryPort`/`ChunkFaqReadPort`/`ChunkPort`）同步去掉冗余 tenant 参数，适配器与调用点批量同步；`getChunkByIdOnly` 为有意的跨租户权限定位，标 `@IgnoreTenant`（用途清单 48 条）；`ChunkRepositoryTest` 改跑 `tenant-line=auto` + `TenantContext`，让隔离断言真正由插件保证 | 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-8** | 2026-11-26 | **tag 读语句去租户条件**：`KnowledgeTagMapper` 6 条读 SQL 删 `tenant_id = #{tenantId}`（`selectByTenantAndIds` / `selectByTenantAndSeqId` / `selectByTenantAndSeqIds` / `selectByTenantKbAndName` / `listByKB` / `selectKnowledgeIdsByTagIds`）；签名暂保留（仓储/服务层参数收口留 tag 批），`deleted_at`、`knowledge_base_id`、`tag_id` 等业务范围保留。**修测试基建 flake**：新增 `PgClusterLock`，把两个真 PG 用例跨 JVM 串行（surefire `forkCount=2` 并发执行 V12 的 `ALTER ROLE` 触发 `tuple concurrently updated`） | 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-9** | 2026-11-26 | **knowledge+wiki 读路径收口**：`ChunkMapper` 的 FAQ 题干查重、`WikiPageMapper.listRecentForSuggestions` 去掉冗余 `tenant_id` 谓词（都已有 `knowledge_base_id` 父键范围）。knowledge+wiki 剩余 11 条 SQL 谓词均为 **写路径**（tag 删/重建/引用计数）与 16 处 wrapper（`KnowledgeRepository` 内部写/读混合、`UserKbPin` 跨租户契约测试、`KnowledgeCatalogAdapter` 端口适配），留给各自域的写路径批与端口批 | 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-10** | 2026-11-26 | **session 域收口**：`SessionRepository` 10 个方法（`get`/`getByIds`/`getById`/`getByTenantId`/`getPagedByTenantId`/`delete`/`batchDelete`/`deleteAllByTenantId`/`setPinned`/`setOwnerId`）去掉租户参数与 10 处 wrapper（含私有 `softDelete`）；`SessionService` 4 处调用同步；`SessionRepositoryTest`/`SessionQueryPagedTest` 改跑 `tenant-line=auto` + `TenantContext`，服务层 Mockito 测试保持自身 context（不被默认租户覆盖）。**memory 域判定保留**：`MemoryScope` 是显式 scope，可能 ≠ 环境租户，70 条条件不退 | 定向 **278/278**（session + message 全家）· 全量 verify **5355/0/2**（app 4373）· 守卫 **55/55** · 金片 1366 未动 |
| **RLS-PR5b-11** | 2026-11-26 | **mcp 域判定（不删）**：`mcp_services` 的 4 条共享目录读（`getByIdForTenant`/`listForTenant`/`listEnabledForTenant`/`listByIdsForTenant`）已在 `SharedCatalogStatements`，TenantLine **跳过注入**，其 `(tenant_id = ? OR is_builtin)` 是唯一隔离 → 必须保留；`mcp_tool_approvals`/`mcp_oauth_*`/`mcp_metadata` 的 13 条按 `service_id/principal` 查询，但调用面涉 MCP 执行与 OAuth 刷新（含后台线程），与 memory 同类风险 → 留待逐路径上下文审计；`updatePartial` 用实体 tenant、`softDelete` 显式 tenant，收益 <1 条，不动 | 本轮无代码改动（工作区干净）· 上轮全量 verify **5355/0/2** · 守卫 **55/55** |

**挂起项（勿主动开工）**：Sa-Token 3-B；JobRunr WP5。触发条件见各方案文档。RLS 已解挂（2026-11-26），按上表 PR 序号推进。

**P2 顺序**（文件数从小到大；前 6 个域用来跑顺流程）：`favorite`(13) → `system`(18) → `vectorstore`(20) → `audit`(20) → `embedchannel`(25) → `agentmanagement`(27) → `model`(38) → `websearch`(52) → `agenttools`(59) → `storage`(62) → `memory`(91) → `im`(106) → `auth`(122) → `datasource`(147) → `wiki`(165) → `mcp`(171) → `session`(212) → `knowledge`(283)。

**阻塞项（已解）**：`knowledge ⇄ wiki` 域级循环——P3-0 用 4 个端口解开，R-1 基线 4 → 2。

### 5.1 历史欠账（不在本次范围；明细见归档）

H7（platform 判据换血）· H8（适配层逻辑化）· H9（管理面模板化）· L11（异常语义守卫扩面）· Q6（`KnowledgeProcessWorker` 构造面）· Q8b / Q9 / Q10 / Q11（三个前端组件拆分 + 前端 lint）· R2c-3d 余项（Ollama 能力端口、`PromptCache`）· M8（响应信封统一，待会签，不排期）。

> 已否决项（L13 / L15 / L19 / L20 / L21 / L22、`CapabilityRegistry`、RBAC 双表合并、端口改名等）见归档 §5.0b，**勿再提案**。

## 6. 环境与运行

- 后端端口 **8083**；PG 独立库名 **`ragagent`**（同实例 :15432 下另有旧仓 `WeKnora` 库 —— **排查数据前先确认库名**：`grep DB_NAME .env` 或看启动日志 jdbc url）。
- 前端：`VITE_DEV_PROXY_TARGET=http://localhost:8083`（vite 默认值已改 8083）。
- `LOCAL_STORAGE_BASE_DIR` 必须持久目录（严禁 /tmp，macOS 会清理 ⇒ 原始文件丢失）。
- **起停服**：`bash scripts/dev/java-server-up.sh` / `bash scripts/dev/java-server-down.sh`（up 自挡端口占用；down 是唯一正确停服方式）。
- **指标面**：`/actuator/health`、`/actuator/metrics`（只暴露 health/info/metrics）；与业务接口同一认证链，匿名 401，带 JWT 200。QA 轮次计数在 `ragagent.qa.turns` / `ragagent.qa.failures`（按 mode 打 tag），终态在 `ragagent.qa.terminal{mode,outcome=done|failed|cancelled}`，首次问答后出现。
- **⚠️ 跑完 `mvn verify` 必须重启后端**（jar 被替换而进程仍跑旧代码 ⇒ 表现为"改了没生效"；用 `spring-boot:run` 时则是 `target/classes` 被就地重写）。
- CI 三 job：guards（`bash scripts/run-guards.sh` 为准）· backend（spotless ratchet + 全量测试 + 灌 `V1__baseline.sql` 进全新 PGroonga 数据库）· frontend（type-check + test + build）。`seed` tag 已推送（spotless ratchet 需要）。
- 全量闸门（**推送/批次收尾必跑**；迭代中按 §9 分档）：
  ```bash
  cd ~/ragagent && env -u SYSTEM_AES_KEY \
    ZZ_PG_JDBC=jdbc:postgresql://localhost:15432/RagAgent \
    JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -B verify
  ```
  **`ZZ_PG_JDBC` 必给**：`GrepChunksRecordingTest` 与 `DatabaseQueryRecordingTest` 默认连 `WeKnora`（CI 的库名），本机库名是 `RagAgent`；不给会在 domains 报 `database "WeKnora" does not exist`，两个测试设计为「不可达即失败、不许跳过」。
  期望：`BUILD SUCCESSFUL` + 各模块测试汇总条数守恒。**旧口径 5257 已过期**（`contract`/`platform`/`boot` 三个模块名都不存在）；2026-11-22 实测 **5256 / 失败 0 / 跳过 2** = framework 217 · model-runtime 333〔跳 1〕· retrieval-engine 321〔跳 1〕· agent-engine 157 · app 4228，之后每批对照。`PATH` 须 `/opt/homebrew/bin` 在前（python3.9 会让 file-size 假红）。
  **环境前置**：PG `max_connections=100`，多个 boot jar 残留会占满连接（实测 5 个实例 = 50 条 ⇒ `too many clients`）。跑闸门前先 `ps -Ao pid,command | grep '[b]oot/build/libs/boot'` 清残留。
- **⚠️ IDE 自动构建会与 Maven 抢 `target/`**：2026-11-19 实测，`clean verify` 期间 IDE 写入半成品 class，domains 测试随机报 `Unresolved compilation problems`（JDT 专属措辞）或 `cannot access Xxx` / `incompatible types`，且每次报错的文件不同。**判别：换一个错误文件就是竞争，不是回归。**
  根因是语言服务器进程用 Homebrew openjdk **27** 启动（`ps -Ao command | grep eclipse.jdt.ls` 可证），与 Maven 的 21 不一致。分两层处理：
  1. **语言服务器 JVM 固定到 JDK 21**：`.vscode/settings.json` 的 `java.jdt.ls.java.home` 指向 `/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`。`.vscode/` 已整体 gitignore，各人本地配置。
  2. **关闭自动构建**：`java.autobuild.enabled: false`，放用户级设置——它会写 `target/classes`，与 `clean verify` 抢目录。
  **该设置对已启动的语言服务器不生效**：2026-11-19 实测，用户级 10-16 就设了这项，但 LS 仍跑 27；`⌘⇧P` → `Java: Clean Java Language Server Workspace` 也不够，**必须完全退出 IDE 再启动**。验证：`ps -Ao command | grep "[e]clipse.jdt.ls" | tr ' ' '\n' | grep -m1 openjdk`。
  若仍复现，二选一：跑闸门前 `pkill -f eclipse.jdt.ls`，或把后端复制到独立目录构建（`rsync --exclude target --exclude .git --exclude frontend`，守卫留在真实仓库另跑）。
- **dev 数据修复（2026-10-20）**：软删守卫误拦窗口（H5b~H5b-fix 之间）里生成失败的 5 条 embed 历史回答，已按会话用 embed `ensure` 补建 `message_suggestion_sets`（状态 `suppressed/disabled`，该智能体追问关闭）；全库 embed 历史已无「缺建议集合」行。
- 前端（触契约时）：`cd frontend && pnpm exec vue-tsc --build --force` + `pnpm test`。

## 7. 测试与安全网

- 回归网：**1,339 契约金片**（2026-11-21 实测条数未变）+ 全量用例（条数以 §12 开工基线为准）；每一步（哪怕纯移动）结束必须全绿。
- 已知偶发（全量并发下，单独重跑即绿，勿误判回归）：`WebToolsRecordingTest.searchWithContentFetchesLeadingPagesViaSharedFetchTool` · `EvaluationContractTest.getTerminalRunsExecution` · `EmbedRateLimiterTest.redisPathSharesBudgetAcrossInstances`。
- **Redis 瞬态族已修（2026-10-19）**：根因是 `EmbeddedRedis` 用 `ServerSocket(0)` 探端口在 `maxParallelForks` 下会撞——后到者借用先到者的实例，先到者 close 杀进程后连接全断。现改为固定端口池 + 跨进程 `FileLock`，红态探针 `EmbeddedRedisPortAllocationTest` 守着；全量连跑 5 遍 0 失败。再见到同类失败按真回归查。
- 覆盖率：**未执行基线**（`-Pcoverage`）⇒ 本项目**不声称任何覆盖率数字**（开放项）。
- 前端：`vue-tsc` 是最终文件集上的最后一步（`tsx --test` 只转译不查类型）。
- **契约金片**：`backend/framework/src/testFixtures/resources/golden/`（`agent-45a/45b/45c/46/46b`、`chat-pipeline-46c`、`modelcontext-46a`，各带 `.sha256`），加载器 `platform.fixtures.GoldenResources` 逐字节校验；"重录"= 按当前实现同步常量并重算 sha256，禁止手改 JSON 或 sha256；新增 bundle 时使用方模块依赖 `framework` 的 `test-jar`。

## 8. 结构地图与守卫总表

### 8.1 现状模块（5）

> 计数口径：`<模块>/src/main/java/**/*.java`，**不含 package-info**（2026-11-21 实测）。

```
framework        233 件（技术适配 + 通用面 + 跨域词汇 vocabulary / tenant）
model-runtime    158 件（llm · modelruntime · embedding · modelcontext · rerank）
retrieval-engine 114 件（engine 69 · retrieval/api · graph · support/artifact/config/telemetry）
agent-engine      90 件（根 · tool · compaction · skills · prompt · budget · domain）
app             1489 件（17 个业务域 + config 装配根）

依赖方向：app → 全部；agent-engine → framework, model-runtime；
          retrieval-engine / model-runtime → framework；framework → 无模块依赖（技术底座）。
（`contract` 与 `shared` 均已解散：跨域类型已归位到各域/引擎 `api`，以及
  `framework/web（SSE 出口四件）`（30 个跨域形状）与 `framework.tenant`（租户 / API Key）。）
```

### 8.2 域内分层（上一阶段方案 §6，本次沿用）

`controller`（绑定/帧写出）· `service`（用例与政策）· `domain`（状态与不变量）· `mapper` · `repository` · `dto` · `client` · `task` · `api` · `support` · `config`（只装配）。
禁止：`service` 引边界层/具体技术（A16/A17）· `domain` 引 Spring/Mapper · `repository` 回引 service · `controller` 跑编排 · `mapper` 放仓储门面（A11b）。

### 8.3 守卫与规则总表（**全部守卫 + ArchUnit**；新增规则前先查这里）

| 守卫 | 语义 | 基线 |
|---|---|---|
| `check-package-cycles.py` | 环/分层/域依赖/SCC（R1~R9） | `package-cycles.baseline.json`（只许减；包级 SCC 5 组） |
| `check-domain-contracts.py` | **R10 域间只经契约**（分档 ⓪①②③；⓪ 含同级 api/dto） | `domain-contracts.baseline.json`（16 条边 / 52 类 = ⓪ 14 · ③ 2 · ①② 0） |
| `check-contract-purity.py` | C1 导入根（纯 JDK）· C3 框架形状（C2 随 contract 消失停用） | 硬零，无基线 |
| `check-contract-sync.py` | 金片键签名变化必须签字 | 1,339 金片 |
| `check-json-key-case.py --strict` | 换锚棘轮 + 冻结覆盖快照 | 冻结面登记 |
| `check-event-face-case.py` | 事件面/路由面命名口径 | — |
| `check-file-size.py` | 大文件棘轮（>600 棘轮，≥800 须登记） | `file-size.baseline.json` |
| `check-hygiene-budget.py` | 卫生预算计数（>100 行方法 / 通用 trim 副本 / ≥8 参构造器） | `hygiene-budget.baseline.json`（106 / 11 / 53，只许减） |
| `check-tool-registry.py` | 工具注册一致性（T1~T4 实现/分发/装配；T5 工具名常量只许在 ToolDefinitions；T6 前端能力表键 ⊆ 后端工具名） | 22 实现 / 22 条分发 / 33 个常量 |
| `check-go-anchors.py` | Go 锚点注释棘轮 | 0 |
| `check-fe-contract-keys.py` | 前端契约键棘轮 | 只许减 |
| `check-stray-dirs.py` | 游离/死包目录 | 0 |
| `check-dead-members.py` | 死成员（main+test+testFixtures） | 0 |
| `check-api-envelope.py` | 统一响应外壳 | 只许减 |
| `check-exception-semantics.py` | 检索引擎 catch 不得清空边界条件 | 0 |
| `check-package-dirs.py` | 包声明 ↔ 目录一致（含 testFixtures） | 0 |
| `check-module-graph.py` | 主码依赖矩阵 · 同包 · 测试边登记 · 测试错位登记 · 夹具包 | 登记表（只许减） |
| `check-platform-shapes.py` | platform 业务形状（业务词包 / 业务词文件 / 红旗命名三档） | `platform-shapes.baseline.json`（15 条） |
| `check-contract-shape.py` | R1/R2 契约形状预算（端口 ≤7 方法 / 行视图禁入 / 字段 ≤20） | `contract-shape.baseline.json`（19 条 = 端口 4 / 行视图 7 / 字段 8，只许减） |
| `gen-contract-consumers.py --check` | 每个 `api` 包 public 类型至少有一个消费者（import 或同包引用） | 硬零 |
| `check-port-budget.py` | R1 端口准入（域内 / 无实现端口 = 0） | `port-budget.baseline.json`（11 条：重锚到全模块后暴露的单域端口） |
| `gen-arch-index.py --check` | `package-info` 与 `docs/architecture/packages.md` 同步 | 硬零 |
| `check-tenant-scope.py` | 跨线程身份必须走 `TenantScope`；禁止裸 capture/replay | 硬零 |
| `check-log-exceptions.py` | log 里禁止 `Throwable.toString()` / `.getMessage()` | 硬零 |
| `check-duplicate-classes.py` | 同一简单类名不得出现在多个模块主码 | 硬零 |
| `check-internal-codes.py` | 主码注释禁止批次号/裸日期戳（ISO-8601 时间示例保留）；旧夹具名不得回流 | 硬零 |
| `gen-module-map.py --check` | 模块/包根、业务域文件/控制器数量与 `module-package-map.md` 同步 | 硬零 |
| `check-version-consistency.py` | Boot/springdoc/MyBatis-Plus jsqlparser/README/wrapper/Dockerfile 版本一致 | 硬零 |
| `check-method-length.py` | 方法长度棘轮（2026-11-23 收紧：>80 行只许减，新增即红） | `method-length.baseline.json`（只许减） |
| `check-parameter-count.py` | 参数数量棘轮（WPQ2c：>7 参方法/构造器只许减，新增即红） | `parameter-count.baseline.json`（只许减） |
| Checkstyle 嵌套硬门 | 嵌套深度（if/for/try 各 max=2，`config/checkstyle.xml`，Maven validate 拦截，零抑制） | 硬零 |
| `check-wiring-points.py` | 装配点清单（W1~W4：@Configuration 必须登记；分类/理由/overview 三处一致） | `wiring-points.baseline.json` |
| `check-doc-truth.py` | 文档事实（README 的模块数/控制器数/package-info 覆盖率必须与代码一致） | 硬零 |
| `check-known-gaps.py` | 已知缺口（类注释声明缺口必须指向 `HANDOFF §11.1`） | 硬零 |
| `check-log-level.py` | 日志级别（warn 不用于 404 / 跳过语义） | 硬零 |
| `check-controller-purity.py` | 控制器纯度（HTTP 面只编排：禁直连 Mapper；裸转发 catch 只许减） | `controller-catch.baseline.json`（只许减） |
| `check-route-policy.py` | 路由权限覆盖（未登记公开路由/幽灵规则/对照表过期） | `route-policy.baseline.json`（384 路由 / 372 规则） |
| `check-controller-entity-imports.py` | 控制器实体导入（C10：只许降） | `controller-entity-imports.baseline.json`（0 / 0） |
| `check-ingest-flow.py` | 入库链路文档（`ingest-flow.md` 引用的类必须存在） | 硬零 |
| `gen-pipeline-map.py --check` | 管线事件表（`pipeline-map.md` 必须与插件代码同步） | 硬零 |
| `gen-port-map.py --check` | Port 对照表（`port-map.md` 必须与接口/实现/调用方同步） | 硬零 |
| `check-qa-flow.py` | 链路文档（`qa-flow.md` 引用的类必须存在） | 硬零 |
| `check-schema-parity.py` | schema 对账（TestSchema 建表 vs migrations/versioned） | 硬零（55 张表） |
| `check-reference-truth.py` | 引用真实性（package-info/公开文档不得断链、旧包名、死路径） | 硬零 |
| `check-capability-kinds.py` | 能力种类边界（跨 kind 直连禁止；同 kind 允许） | 硬零 |
| `check-package-info-fields.py` | 业务域 package-info 四要素（种类/入口/契约面/依赖） | 硬零 |
| `check-package-size.py` | 业务域包规模（>30 只许降；26-30 报警） | `package-size.baseline.json` |
| `check-comment-narrative.py` | 迁移叙事棘轮（注释只讲现在，不写迁移史） | `comment-narrative.baseline.json`（0） |
| `check-comment-decor.py` | 注释装饰（禁止整行横线分隔，统一 `// ── 段名 ──`） | 硬零 |
| `gen-domain-index.py --check` | 业务域索引（`domain-index.md` 必须与分类/源码同步） | 硬零 |
| ArchUnit `ArchitectureRulesTest` | A1~A20（含 A16/A17 边界禁令、A18 状态所有权、A19 分层、A20 装配契约） | 各基线只许减 |

**全量闸门执行顺序（2026-11-23 fail-fast 优化后）**：
`validate`（Checkstyle 嵌套硬门）→ `generate-sources`（Javadoc 引用校验）→ 编译/测试编译 → **`process-test-classes`（50 守卫 + spotless 格式检查）** → `test`（4292 条测试）→ `verify`（Javadoc 等）。
守卫与格式检查已从 verify（测试之后）前移到 process-test-classes（测试运行前）——静态问题在测试前暴露，**探针实测 6.6s 即拦截**。

**本地快速工作流**：
1. 改代码后先跑 `mvn -B process-test-classes`（**~75 秒**：编译+全部 50 守卫+格式检查，不跑测试）——静态问题在此暴露；
2. 局部改动用 `mvn -pl app -am test -Dtest=XxxTest` 跑受影响测试类（几秒到几十秒）；
3. 全量 `mvn -B clean verify`（含 4292 测试）只在最终验收跑一次。
原因：原绑定 verify（测试之后）导致每次全量闸门先跑 3~4 分钟测试才发现守卫失败，改完又重跑全量，效率低。前移后静态问题在测试前暴露。

> 守卫总数以 `scripts/run-guards.sh` 的**汇总行**为准（当前 **50** 条；`^run ` 行 50 处，另 1 处 `run` 在注释里）；本表是语义索引，二者增删要同步。

## 9. 落刀方法论（精要；**全量判据见归档 v0.2.0 §13/§14**）

1. **固定套路**：侦察（图分析+引用面）→ 动前断言（零入度/引用面白名单）→ `git mv` → FQN/import 修复（编译驱动）→ 定向测试 → 全量闸门 → 提交；**一次只搬一个包簇**。
2. **搬前三道判据**：① 同包裸名共居检查；② 消费域核查（只被本域用 ⇒ 回域，不进契约）；③ §5.1 三测 + **持久化形状排除**（内部件/实体字段类型不得进 `api`）。
3. **三维闭包预检**：import + **同包裸名** + **字符串 FQN/注册名**（三类全查，缺一必栽）。
4. **`git mv` 后必须 `--rerun-tasks`**（时间戳让增量编译认为"已编译" ⇒ 测试静默少跑；每批必须核对测试条数守恒）。
5. **换锚五处**：`FROZEN_PREFIXES`（json-key）· `file-size.limits` 键 · json 键文件路径 · SCC 基线成员 · 扫描名单（`_source_roots.py` 的 `MODULE_DIRS` 一行覆盖多脚本）。
6. **编译是最硬判据**：同包裸引用/测试树同名包只有编译能揭穿；"改实现"必须**同步清 import**（R10 按 import 计边）。
7. **javadoc 是模块边界探针**：跨模块 `{@link}` 断链即报；契约模块内严格（FQN 降级 `{@code}`）、其它模块宽松，**不要用一把尺子扫全仓**。
8. **守卫必须能红**：新增/改守卫配红态探针；**判据自证**（退出码不经管道；数字能自计数就自计数）。
9. **搬构建插件必须连配置块**；**资源归属看"谁加载"**；新模块建好核对"测试条数总量守恒"（`build` 绿 ≠ 测试跑了）。
10. **先测后改**：行为变更先给失败测试/反例；金片/合约测试会挡住"看起来对但违约"的改动。
11. **改名/批量替换**：只替换"匹配文本本身即完整类型"的 FQN；带左边界排除（`(?<![\w.])`）；每批编译 + 跑 `check-package-cycles.py`。
12. **baseline `--write` 不是消红按钮**：先区分 ①换锚 ②分类缺失 ③真违例；存在新增时 `--write` 必须拒绝。
13. **用例层欠账收敛三手法**（L36~L45 清零 69 类时定型）：① **门面化**——service 注入 mapper ⇒ 建 `repository/XxxRepository` 薄转发；② **端口化**——service 依赖具体类（task 执行器 / client / 调度的 Scheduler）⇒ 抽 `domain` 或 `support` 的窄接口，实现侧 `implements`；③ **落点纠偏**——类本身没错、住错包（适配器 → `api`、`@Configuration` → `config`、Redis 实现 → `repository`/`runtime`）。**落点先过三关**：C10（控制器不 import `..domain..`）· A16（包名任一段等于 `controller/mapper/task/client/channel`）· 包规模红线（>30 文件）——三者常互斥，`support` 往往是唯一都放行的地方。

## 10. 批次纪律（v0.2.0 §15.2 十二条，全部保留）

1. 一次只动一个轴、独立提交独立全绿、双端闸门。2. "同 PR 带前端"核到视图层字段读取。3. 键名替换分清三类键（线格式/系统设置与 i18n/本地态）。4. 触 HTTP 面做真实冒烟；金片重录先看对比器。5. 每批写回 §12。
6. **规则型/守卫型测试必须发明可证伪的探针**（没探针的规则等于没规则）。7. 注册类扩展点必须实测行为（静默失效）。8. 拿日志/行为当证据前先读被验对象的类注释。9. **动包/类落点的批次，包结构守卫必跑**（build 已含 guards，此为显式复核）。
10. 跨进程 JSON 键名按"权威"分桶（REST=camel/SSE=对外权威面/RFC 原文/词表）。11. **闸门退出码必须显式取用**。12. **"看得见的数字"要自计数**。

## 11. 非目标（冻结面，勿列入修复）

**① 外部决定**：connector 第三方线格式 · provider 请求体 · websearch metadata · image_info（docreader）· rerank `RankResult` · MCP OAuth 载荷 · langfuse `lf_*` · IM 平台 ACK · i18n 与系统设置键。
**② 协议/行为面（需拍板）**：引用协议标记 · wiki 摄取契约标签 13 个 · chatpipeline/evaluation 模板标签 · 工具名 36 个与 schema enum。
**③ 落库/DDL 形态**：列名与 SQL 参数 · jsonb 列 · 检索引擎索引文档字段。
**Go 零值时间哨兵**：形状变更，另批。

### 11.1 已知缺口登记（代码注释只留一行指针：`见 HANDOFF §11.1`）

> 口径：状态（设计取舍 / 待实现 / 待核查）、影响、替代路径。新增缺口登记在这里，不在类注释里展开。

| # | 缺口 | 状态 | 影响 / 替代 |
|---|---|---|---|
| 1 | 跨租户共享（org-share / shared-agent） | 设计取舍 | 不实现跨租户授予链；同租户按成员角色授权，API Key 按租户隔离 |
| 2 | 资源目录 / 共享授权解析（产物、附件） | 设计取舍 | 产物下载恒 404；消息文件代理对 owner ≠ caller 恒 403；公开资源走预签名 URL |
| 3 | 初始化 `storageBackendId` 解析分支 | 待实现 | 该字段被忽略、按缺省存储处理；先建后端再切换 |
| 4 | `POST /system/sandbox-check` | 待实现 | 路由未登记，Spring 返回 404 |
| 5 | 连接器目录中的规划项 | 待实现 | 目录 17 条 / 实现 9 个；未实现类型不可创建 |
| 6 | Agent 推荐问题的 Wiki fallback | 设计取舍 | 无 FAQ/chunk 的知识库推荐问题恒空；手工配置开场问题 |
| 7 | `allowed_tools → capability` 派生表 | 待实现 | 只做白名单过滤，不派生能力表 |
| 8 | 模型运行时 debug / langfuse 装饰器 | 设计取舍 | 只有 `LangfuseChatClient` / `LangfuseReranker`；embedding/rerank debug 装饰不存在 |
| 9 | Langfuse 概率采样 | 待实现 | `sampleRate` 在 (0,1) 时不生效，trace 恒采样 |
| 10 | 提示词缓存指纹元数据 | 待实现（非行为面） | `prompt_prefix_fingerprint` / `call_purpose` 未写入 span |
| 11 | 消息建议的 Langfuse span | 待实现 | 该链路无 trace |
| 12 | 向量店进程内引擎注册表 | 设计取舍 | 注册表为空，连通性探测走厂商直连 |
| 13 | OpenSearch 超大批量 scroll | 待实现 | 单次写入超批量上限时不分页；调小分块批量 |
| 14 | Ollama 私部署分支 | 设计取舍 | 只支持 `localhost`，不处理自定义私部署路径 |
| 15 | 工具 SPI 迁入契约层 | 已关闭 | `AgentTool` / `BaseTool` 已在 `agent-engine/api`（`ToolDefinitions` 在 `model-runtime/llm/api`） |
| 16 | 审批闸门未装配 | 设计取舍 | MCP OAuth / 工具审批受理分支返回 500，不静默放行 |
| 17 | IM 知识桥接的存疑接线 | 待核查 | 生产 `/info` 与 `/search` 的 KB/检索面恒为空 |
| 18 | Wiki 页面 → chunks 同步 | 待实现 | Wiki 内容不写入 `chunks`，不参与常规 RAG；走 Wiki 专用检索 |
| 19 | `Provider.validateConfig()` 生产接线 | 已关闭（Q1） | `ModelConfigValidator` 在模型保存（创建/更新/凭据）路径统一调用，只做结构校验 |
| 20 | `system → auth.adapter.AdminUserAdapter` 跨域直连具体类 | 待实现 | `AdminUserAdapter` 未实现任何接口，system 两个 service 直接注入（字段名却叫 `adminUserPort`）；根治需在 `auth/api` 声明端口并把 `CreateUserResult` 上提。P2-4 移动时暴露，现登记在 R-1 棘轮基线 |
| 21 | CORS `allowedOriginPatterns("*")` + `allowCredentials(true)` 并存（`config/WebConfig`） | 待核查 | 任意来源可带凭据跨域；白名单化需部署事实（前端同源拓扑、embed 宿主页清单），随部署另批收紧 |
| 22 | 系统维护通道（启动恢复/超时清理）靠 JdbcTemplate 直写绕开 `TenantFilterGuard` 隐式豁免，无显式声明 | 已处置（W6 D2） | 非漏洞：`ChunkAccessGuard` 已对检索面强制 kb.tenant_id==当前租户校验；维护 SQL 由 ApplicationReadyEvent 系统调度，全局操作属设计语义。已补 3 类 Javadoc 显式声明 + guard 系统通道段；若将来做 RLS 必须走 'system' 哨兵 |
| 23 | outbox `dedupe_key` 部分唯一索引只覆盖 `pending`/`dispatched`（`uq_job_outbox_pending_dedupe`），`sent` 后同 TaskID 可再入队 | 已结项（P5-5） | 语义保持不变（wiki 复用 TaskID 需要）；补真 PG IT `JobOutboxExecutionIT.dedupeKeyIsScopedToActiveStatuses` 钉住「pending 重复拒绝、sent 后可再入队」。TestSchema 不做 partial index（H2 不支持），dedupe 语义只在真 PG 覆盖 |
| 24 | `Hs256Jws.verify` 对 `exp`/`nbf` 缺失放行（时间校验只在 claims 存在时执行） | 已关闭（P5-5） | `exp` 已内化为必填：缺失/非数值返回 `malformed`；`nbf` 仍可选。新增 `Hs256JwsTest` 7 条；仓内签发点均带 `exp` |
| 25 | runtime 任务操作端点（删除/取消/立即执行/清空死信）恒 503；`allowed_actions` 恒空 | 已实现（P5-5） | `run_now`（FAILED/SCHEDULED 重新入队）与 `delete`（FAILED/SUCCEEDED）返回 204；`purge archived` 清 FAILED；`cancel` 对 active 无可靠语义，不下发。`allowed_actions` 按当前状态计算，前端门控生效 |

> **包重命名（2026-11-24）**：`@ragagent/shared-chat`（`frontend/packages/shared-chat`）已更名为 `@ragagent/chat-kit`（`frontend/packages/chat-kit`）。本文中更早的记录保留原名，属历史事实。

### 11.1.1 大类点检结论（2026-12-05）

**AgentEngine（558 行，`agent-engine/react/AgentEngine.java`）——登记不拆。**
构成：字段与注释 ~89 行、构造装配 ~42、setter/seam 委托 ~127、执行入口 ~84、主循环与内部记录类型 ~90、finish-reason/工具编码 ~36。最大内聚簇 127 行（<150）；移出后主类 ~431 行（>300）；重逻辑已在 ThinkPhase/ActPhase/ObservePhase/FinalizePhase/SteerIntake/ReActIteration 六协作者。拆分三判据全不满足。

**ElasticsearchV8RetrieveRepository（482 行，`retrieval/engine/elasticsearch/`）——登记不拆。**
构成：字段/构造/索引名 ~90 行、索引自举与 mapping 探测 ~71、存储估算 ~24、文档转换 codec ~108、检索/写入委托 ~51、copy/move 编排 ~63。最大内聚簇 108 行（<150）；移出后 ~374 行（>300）；bulk/查询面已在同包 `ElasticsearchV8IndexWriter`(319)/`ElasticsearchV8SearchClient`(157)，剩余为 façade+codec+自举+copy 编排。拆分三判据全不满足。

## 12. 执行记录（本次重构；模板：批次｜内容｜读数｜验证）

| 批 | 日期 | 内容 | 读数 / 验证 |
|---|---|---|---|
| **P0/P1 复核修复批** | 2026-12-05 | **评审收口三修复 + 守卫入库**：① outbox 终态失败直接 `markDead`（修复前回 `pending` 致 relay 再入队、JobRunr 整生命周期重跑——maxRetries=3 时确定性任务最多执行 ~12 次、wiki 死信归档 3 行；补 maxRetries=3 回归 2 条）；② `DocReaderClient` 生命周期（`@PreDestroy` 优雅关闭 + `reconnect()` 关旧 channel + 探活失败新 channel 不泄漏；修复前 netty event loop 随重启/重连无上界累积）；③ `SaTokenWiring` fail-fast 护栏（`ragagent.auth.sa-token-redis-required` 生产默认 true：Redis DAO bean 缺失启动即败，防 sa-token 升级后自动装配静默消失→多副本会话不共享且零报错）；④ `error-i18n-inventory --allowlist --check` 入 `run-guards.sh`（63→64）+ inventory.tsv 重生成（26 处行号漂移归位）+ 红态探针有效；⑤ 文本真值收口：删 `memory/datasource.redis-enabled` 死配置、wiki/knowledge 注释去队列叙事、MCP 文档 fail-open 失真修正、jobrunr 台账 §9.1 状态机对齐、p0-p1 计划 commit 列回填、测试注释 V1~V6、AGENTS.md/HANDOFF 入口计数 64 并去具体测试数（根治漂移）、§11.1 补 #23~25（dedupe 收窄/Hs256Jws exp/503 端点） | `mvn -B clean verify` BUILD SUCCESS：app **4707/0/0/1**（+8=评审批新测试）· framework 236 · model-runtime 299〔跳1〕· retrieval-engine 158 · agent-engine 168 · **64 守卫全绿** · 定向：Outbox handler 4/4（+2）· DocReader 8/8（+3）· SaTokenWiring 3/3（新）+AutoConfig 2/2 · JsonIdReference 5/5（样例空文档容忍；用户拍板保留其注释版样例、该文件不入本批提交） |
| **SB-V1** | 2026-12-03 | **新 V1 基线重建**（方案 [schema-baseline-v1-unification-2026-12-02.md](plans/schema-baseline-v1-unification-2026-12-02.md) Task 0~14）：57 表单一 V1；51 个 `bigint` 代理键 + 6 复合键；`models/skills` bigint、`models.code` 自然键；48 个 `tenant_id bigint`；全时间列 `timestamptz`；28 表 `deleted_at`；57 表 RLS ENABLE+FORCE；Java 对象 ID `Long`、外部协议十进制字符串（`IdCodec`）；Task 14 修 TestSchema（passports/customers bigint、temporary_documents timestamptz）、新增 `TestIds`/`Ids`、重录 OpenAPI 与 wiki ID 金片 | 见 2026-12-03 交接更新：`mvn -B clean verify` / PG IT / 前端 / 守卫 全绿 |
| **EI-B15** | 2026-11-28 | **删旧设施与残余出口归位**（已提交 `79173b53c`）：24 个枚举去 `legacyResponseCode`；删 `ErrorCode`/`ErrorResponseCodeMapper`；`AppError`/`BizException` 纯文案工厂与 4 参构造删除；14 个残余出口改业务码（System 设置 2、VectorStore 7、检索连接测试 1、RBAC 兜底走 FrameworkCode）；资源 935 键 × 7 语种；新增 `DomainCodeMessagesTest`（全码 × 七语种渲染） | 全量 verify **5453/0/0/2**（framework 194 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4437）· 守卫 **55/55** · 前端 **837/0 + type-check** · 测试数 -5/+1 已解释（删 5 个纯文案旁路/空测试，增 1 完整性测试） |
| **EI-B14** | 2026-11-28 | **对外十位码统一切换**（已提交 `d03d4e159`）：`ErrorResponseCodeMapper` 改为业务码直接对外（未登记纯文案仍按 HTTP 回落通用段）；路由 403 信封携带 `ConfigCode`（1001004065/066/067）；租户自建关闭 2005 → `TenantCode.CREATION_DISABLED`；前端 5 处旧码分支（2005/2200/2201/2300/2400/2401）换十位码；epoch 掩码排除 `code`。金片由真实响应重录 **1130 份**，新增 `scripts/tools/audit-golden-refresh.py` 语义审计（仅 code/掩码动态值，message/details/事件结构不变）；`sys-info.json` 去 `dbVersion` 经 `check-contract-sync --write` 签字；15 个测试类的内联旧码断言改钉业务码（framework 4 + retrieval 1 + agent 1 + app 15 类） | 全量 verify **5457/0/0/2** · 守卫 **55/55** · 前端 **837/0 + type-check** · 金片语义审计 1130 通过 · 金片签名基线与前端 api 层已核对 |
| **EI-B14-0** | 2026-11-27 | **金片刷新基建统一**（未提交）：`GoldenContract` 成为唯一开关（`-Dcontract.refresh=true|all`）与唯一读/比较入口（`text`/`check`），重录写掩码后实际响应原字节并打印 `REFRESH <name>`；两侧先语义归一、再同掩码、再 `deep` 比较。8 个自维护 `REFRESH_FIXTURES` 的类全部改走共享开关；29 个契约测试类、约 460 处内联 `assertEquals(golden(...), raw(...))` 收口到 `GoldenContract.check`；24 个类里已无调用的本地 `golden()`/`GOLDEN_SEMANTIC_MAPPER` 删除；`OpenApiExportTest` 同开关。刷新演练重写 **861** 份金片、309 条测试全绿后整批还原 | 全量 verify **5457/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4439）· 守卫 **55/55** · 契约定向 309/309 · 金片 1366 未动 · 工作区 34 个测试文件待提交 |
| **EI-B14 尝试** | 2026-11-27 | **对外十位码切换（未完成，已回退）**：三次尝试分别验证了映射器身份切换、前端 5 处分支、`RoutePolicyInterceptor` 信封带码、`Faq/KnowledgeSearchMove` 的 epoch 掩码排除；全量金片经「枚举 legacy + 七语种模板反推」批量更新约 500 份后，剩余约 20 个测试类因**同文案跨端点不同码**与内联断言长尾无法收口。已 `git checkout -- .` 全部还原，HEAD 仍为 `5b8ef8087`，工作区干净。下一会话必须先做 B14-0（统一刷新开关），再一次性由真实响应重录 + 审计 | 回退后工作区 0 改动 · 守卫 **55/55** · 最近绿色 verify **5457/0/0/2**（app 4439） |
| **EI-B13b-d** | 2026-11-27 | **非 BizException 出口收官**（未提交）：B13b 认证/路由/文件服务（`AuthCode` +18、`ConfigCode` +3、`StorageCode` +9；`WsAuthService`/`AuthFilter`/`APIKeyAuthChannel`/`APIKeyGateResponses`/`RoutePolicyInterceptor`/`FileServeHttp`/`FileProxyService`/`FileProxyController` 全部业务码化，`Rejected` 携带码）；B13c SSE（`AgentEngine` 带码才 wireText、`SessionAgentQaService` en-US 渲染）；B13d Validation 56 处中文转英文 + 34 份金片 details 同步 + 取消解析落库文案转英文（2 份金片）+ 错误上下文中文残留 0 | verify **5457/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4439）· guards **55/55** · 认证/路由 **122/122** · 文件/流/wiki/websearch **177/177** · Validation/契约 **95/95** · `EngineRecordingTest` 20/20 · 金片 36 份 details/message-only 更新（码/状态不变） |
| **EI-B13a** | 2026-11-27 | **非 BizException 出口（过滤器切片）**（未提交）：`StaticErrorRenderer`（framework，Spring 装配 renderer + `ErrorLocaleResolver`，静态出口按请求头渲染）；`EmbedAuthFilter` 14 处直写迁移到 `ChannelCode`（新增 FILTER_CHANNEL_ID_REQUIRED / FILTER_PUBLISH_TOKEN_REQUIRED / ORIGIN_NOT_ALLOWED / RATE_LIMIT_EXCEEDED / DAILY_LIMIT_EXCEEDED / WORKSPACE_UNAVAILABLE，复用 INVALID_VISITOR_ID / TOKEN_INVALID / EMBED_CHANNEL_DISABLED / TICKET_CUSTOMER_TOKEN_REQUIRED）；写出器改用 Jackson 单键体，形态不变 | verify **5457/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4439）· guards **55/55** · `EmbedContractTest` 2/2（含新增中文头/默认英文真实 REST 断言）· channel 定向 12/12 · 金片零漂移 · 三件套索引重生成 · inventory 1,212 行不变 |
| **EI-B12** | 2026-11-27 | **错误码 i18n：agentmanagement / initialization / memory / favorite / audit / config**（未提交）：`AgentManagementCode` 29（013）· `InitializationCode` 30（004，1001004022 起）· `MemoryCode` 22（015）· `FavoriteCode` 5（016）· `AuditCode` 6（009）· `ConfigCode` 4（004）。资源 790→886 键 × 7 语种。95 个基线创建点全部迁移：智能体 CRUD/建议问题 9 态（`AgentConfigJson.validateSuggestions` 返回 `SuggestionError(code,args)`）/技能目录异常按类型映射；初始化配置与模型连通性（中文存量文案转英文默认、SSRF 指引三段模板、`requireModel(id,code)`）；记忆 16 端点兜底与冲突/敏感/禁用（`fail(err, MemoryCode fallback)`）；收藏；审计流（原始诊断进 details）；路由 workspace 校验四态。金片 15 份 message/details-only 重录（码/状态不变）。memory 设置项 details 与 ASR 200 载荷中文留 B13/非信封出口 | verify **5456/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4438）· guards **55/55** · 定向 **218/218** · 新增 `AgentManagementErrorI18nContractTest` 4 + `MemoryErrorI18nContractTest` 3 · 三件套索引重生成 · 前端未动 · inventory 1,212 行 / `of` 1,172 |
| **EI-B11** | 2026-11-27 | **错误码 i18n：datasource / channel / storage / websearch**（未提交）：`DataSourceCode` 32（012）· `ChannelCode` 54（017）· `StorageCode` 24（005）· `WebSearchCode` 25（008），资源 655→790 键 × 7 语种。124 个基线创建点全部迁移：数据源 CRUD/连接/凭据/标签桥（`DataSourceErrors` 按 `ConnectorException` 子类归一，`DataSourceException` 携带码）；embed 三面 + IM CRUD/微信扫码（`plainError`/`plain`/`EmbedError` 三漏斗改携带码，换票拒绝与访客门拆码）；存储后端 CRUD/连接测试/SSRF/引用守卫（连通性 200 载荷经 renderer en-US 渲染，引擎两处中文转英文默认）；websearch provider 配置校验（`ProviderConfigException` 携带码+参数、保留英文 `getMessage()` 供 200 测试载荷）。`EmbedAuthFilter` 纯字符串与 `PureNotFound`/`TenantMissing`/`TestFailure` 留 B13 | verify **5449/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4431）· guards **55/55** · 定向 **233/233** · 金片：datasource 39 全零漂移、channel 108 全零漂移、storage `sys-storage-check-{bogus,badjson}` message/details-only 重录（码/状态不变，逐文件核对）、websearch 全零漂移 · 新增 `DataSourceErrorI18nContractTest` 4 + `ChannelErrorI18nContractTest` 4 · 三件套索引重生成（379 包）· 前端未动 · inventory 1,211 行 / `of` 1,082 |
| **EI-B10** | 2026-11-27 | **错误码 i18n：mcp 全域**（未提交）：`McpCode`（模块 014）77 码——服务 CRUD 与 builtin 守卫/stdio 拒绝/凭据/连接与工具资源 concat 链/控制器兜底 10 面/SSRF（B8 同款白名单指引模板）/请求体/使用说明生成 8 码/目录快照 11 码（含 OAuth required 信号与 refresh 内部追踪两码）/OAuth 流程 17 码（approval 与 authorization 同结构文案按入口拆码，workspace mismatch 共码）/审批策略 5 码/embed 解析。资源 578→655 键 × 7 语种。迁移 110 个创建点（108 of + 1 参数化 of）；`McpMetadataException` 工厂直接收码（kind 保留供 handler 重映射）；`rawMessage(e, renderer)` 升级为 en-US 渲染（4 个控制器注入 ErrorMessageRenderer）；`McpTestResult` 载荷与 `McpServiceUrls` 协议契约文案登记排除；EMPTY_BODY 七处引用改指 `FrameworkCode.JSON_EMPTY_BODY` | verify **5441/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4423）· guards **55/55** · mcp 域定向 **365/365** + 契约测试 5/5 · 金片 16 个 mcp 面 15 个零漂移 + `mcp-create-ssrf-rejected.json` message-only 重录（码/信封不变，中文拼接 → 英文模板，diff 逐字核对）· inventory 1204 行（mcp 109：108 of + 1 参数化）· 三件套索引重生成（packages.md 378 包）· OpenAPI 无变化 · 前端未动 |
| **EI-B5** | 2026-11-27 | **错误码 i18n：knowledge 管理/访问/FAQ**（`97326777e`）：`KnowledgeCode`（模块 010）140 码——知识库（含 vector store 2200/2201 显式登记）/文档任务/文件夹/标签/批量与路由守卫/FAQ 条目与重复校验/FAQ 导入/文件代理/字段级详情 4 码；140 码 × 7 语种（资源 304 键）。迁移 206 个创建点（KBService 19/TagService 17/FaqGuard 16/FolderService 13/RouteGuards 12/FaqEntryCommand 12/FileService 10/CloneService 9/FaqDuplicateChecker 9/KnowledgeController 8/FaqImport 8/FaqController 7/其余 40+）；源头化：resource_urls 两异常按类型映射、克隆/搬移兼容性四码直接抛 BizException、分页详情经 `LocalizedText` 渲染 | verify **5415/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4400）· guards **55/55** · 金片签名 1366 未动 · OpenAPI 无变化 · 金片 message-only 定向重录（8 契约 + 9 内联文件，逐文件语义 diff）· 新增 `KnowledgeErrorI18nContractTest` 4/4（七语种/信封/2200/1003 前缀）。修正 B4 误记读数：4750→5415（= B0 5375 + B1~B5 新增 40） |
| **EI-B6** | 2026-11-27 | **错误码 i18n：knowledge 分块/Wiki/索引/存储**（未提交）：`KnowledgeCode` 追加 65 码（0141-0205）+ 新建 `WikiCode` 27 码（模块 011）——分块读写与访问守卫/编辑与回滚/生成问题/向量索引/摘要/本地与 provider 存储/配置解析/预览；wiki 页面与修订/文件夹/请求体/维护/图谱统计/KB 访问。资源 304→396 键 × 7 语种。迁移 143 个创建点，knowledge 域 353 行基线 **0 个非 `of`**（净 +6 为源头化新增）；2400/2401/2402/2403 四码映射，`DuplicateKnowledgeException` 改收 `DomainCode`（`existingKnowledgeId` 保留）；`WikiErrorMapper` 按异常类型映射、未知异常诊断进日志 | verify **5422/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4407）· guards **55/55** · inventory 1184 行 / `of` 529 · 金片 message-only 5（`chunk-list-badpage/badsize`、`chunk-q-delete{,-created,-none}`）· 新增 `KnowledgeChunkErrorI18nContractTest` 4/4 + `WikiErrorMapperTest` 3/3 · OpenAPI 无变化 · 前端未动 |
| **EI-B7** | 2026-11-27 | **错误码 i18n：session 全域与 SSE 残口**（未提交）：`SessionCode` 101 码（模块 018）——会话/消息/产物/续传流/停止/steer/临时附件/QA 解析/标题生成/消息建议/资源 URL 模式/分页详情。资源 396→497 键 × 7 语种。迁移 154 个创建点；`SessionStopService` 的 8 处 `ofHttpStatus` 全改业务码，建议服务删英文子串分派，附件校验与 Jackson/data URL/管线诊断去文本化；`MessageFormat` 单引号按 `''{0}''` 转义 | verify **5426/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4411）· guards **55/55** · 金片 message-only 9（`session-list-page-*` ×4、`session-list-viewer-api`、`msg-load-before-bad`、`st-post-bad-json`、`qa46d-kse-bad-json/unknown-kb`）· 新增 `SessionErrorI18nContractTest` 4/4 · 明细分类备注 2 行（steer 助手按参数收码） |
| **EI-B9** | 2026-11-27 | **错误码 i18n：model-runtime 与 Agent 内部诊断**（未提交）：`ModelRuntimeCode` 18 码（模块 020）——25 厂商校验按场景归一（厂商名作 `{0}`），Remote API 出站/响应读取 10 码；71 个创建点全部迁移，provider HTTP 状态与响应体只进日志；`ModelRuntimeAssembler` 对已带码异常原样上抛。Agent 内部经 `ErrorTexts` 注入 `ErrorMessageRenderer`（英文），工具结果不再出现 `code_<码>`；`ModelDebugController` 按英文渲染业务码 | verify **5432/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4414）· guards **55/55** · 新增 `AgentErrorRenderingTest` 3 + `ModelRuntimeErrorI18nContractTest` 3 · `md-chat-bad-source` 金片零漂移 · pending：`ModelRuntimeAssembler` 的 model not found / model ID empty / base URL SSRF 仍为普通 RuntimeException（B13 处置） |
| **EI-B8** | 2026-11-27 | **错误码 i18n：model / vectorstore / retrieval-engine**（未提交）：`ModelCode` 41（006）· `VectorStoreCode` 14（007）· `RetrievalCode` 8（021），资源 515→578 键 × 7 语种；85 个创建点迁移（模型 CRUD/凭据/调试 21 态/Ollama 5；向量库 CRUD/连接测试；多库检索与 2200/2201）。`MODEL_IN_USE` 2300 / 向量库域校验 1010 / 2200/2201 全部保持；SSRF 改七语种模板并保留白名单指引；连接器固定诊断与向量库 3 个纯文案漏斗登记在册 | verify **5436/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4418）· guards **55/55** · 金片 message-only 5（`model-create-ssrf`、`w5b-ollama-*-down` ×3、`w5b-progress-missing`）· 新增 `ModelErrorI18nContractTest` 4/4 · `HybridSearchServiceStoreGroupTest` 改钉业务码 |
| **EI-B4b 修正** | 2026-11-27 | **TenantCode 模块段归位**（`de3ee4ca0`）：74 码 `100102xxxx`（模块段 020，与 model-runtime 预留段冲突）改为 `1001002xxx`（模块 002），七语种资源键同步；码语义与对外映射不变 | 定向 auth/tenant 测试全绿 · guards 55/55 · 全量 verify 见 EI-B5 行 |
| **EI-B4a+B4b** | 2026-11-27 | **错误码 i18n：auth 域全域清零（提交 2ecba30d8 + f580322b4）**：`AuthCode`（模块 003）67 码（登录 3/参数 3/注册族 7/密码策略 4〔按端点拆码：注册面旧 1010、管理面 1000〕/auto-setup 3/邀请族 5〔410〕/认证头与令牌 8/改密 4/OIDC 3/管理员 4/API-Key 11/API-Principal 8）+ `TenantCode`（002）74 码（RBAC Kind 10 经 as* 助手映射 + 成员/邀请/配置〔阈值 5+上限 4 带 {0}〕/建区〔CREATION_DISABLED 保持 legacy 2005 前端分支〕/区管理〔BUCKET_NAME_CONFLICT {0}〕）+ `SystemCode`（004）21 码（管理员面/密码重置/平台 Key/任务队列/DocReader）。源头化：LoginResult.Reason、RegistrationException.Kind(+args)、TenantRbacException.as* 按 Kind 映射、四个 validator/助手收 DomainCode。坑位入账：ErrorCodeWiring 漏 Mapper 注册全族回落 HTTP 码（金片拦下）、MessageFormat 数字千分位（String.valueOf 解）、en 哨兵逐字（tenant 原词保留）、doublePrefix wire 文本直拼 | verify **4750/0/0/0** · 守卫 **55/55** · auth 面 64/64 + TenantCatalog 10 + TenantMember 23 + System 19 全绿 · 金片漂移仅 sys-reconnect 系 3 文件（新契约刷新，存量 error 信封形保持）· inventory 1174 行 / of:178 · 前端 837/0 + type-check |
| **EI-B0~B3** | 2026-11-27 | **错误码 i18n：基线冻结 + 基建 + 边界接线 + 框架面（提交 cfd073324 / cdfc26c5e / b6e023696 / ba87afecb）**：`B0` 1,172 创建点零漂移核销（inventory.tsv + `--check` 守卫）+ 旧码消费/非 Biz 出口双清单 + 七语种术语表 + en-US 偏离同步蓝图/roadmap；`B1` DomainCode/CodeCache/FrameworkCode(30)/ErrorResponseCodeMapper/AppError 双轨/ErrorMessageRenderer/ErrorLocaleResolver（默认 en-US）；`B2` GlobalExceptionHandler 按请求语言渲染接线 + CustomerCode 试点 2 码（信封逐字节不变）；`B3` 框架 13 点全迁 + Validation 双语 + SSE Locale（虚拟线程闭包传参）+ 前端默认 en-US + 81 金片审查重录 | B0 闸门基线 verify 5375/0（注：含 per-class 双计，模块真实 4714）· B2 verify 4744/0 · B4b 终态 **4750/0/0/0** · 契约同步守卫签字 · 资产在 [error-i18n-baseline/](internal/plans/error-i18n-baseline/) |
| 批 | 日期 | 内容 | 读数 / 验证 |
|---|---|---|---|
| **L1~L8** | 2026-11-25 | **挂件登录模式与宿主 SSO 收口（7 提交，方案 [embed-login-mode-sso-remediation-2026-11-24.md](internal/plans/embed-login-mode-sso-remediation-2026-11-24.md)）**：`L1` 三列密钥 AES-GCM 加密落库（V10，`EmbedSecretCodec` 严格口径：已配钥拒收明文行）+ ADMIN 回显端点（写审计）+ 轮换三列定向 UPDATE + prev 空到期即失效；`L2` 会话归属校验（客户票只碰自己会话/匿名出示同一访客 id，不符 404）+ 登录改归 `claim`（访客历史全改归客户）+ `viewer` 身份端点 + `EmbedIdentity(visitor,customer)` 单分量随快照传递 + 记忆主体认 embed 身份里的客户；`L3` 客户身份断言改标准 JWS（HS256，aud/sub/iat/exp 契约 + 8 原因码，`CustomerIdentityToken` 替换退役自定义两段式）；`L4` 登录模式服务端强制（`EmbedAccessPolicy` 九格矩阵；required 渠道匿名票 403/渠道密钥只通 exchange+config/切模式旧票立即失效；`identify` 移除；authMode 写入严格校验 + 身份模式自动生成密钥 + 客户停用 403）；`L5` 换票豁免按 IP 桶 + 装载器取票 no-store；`L6` 装载器只递票模式（data-iframe）+ `refreshIdentity`/`logout` + 嵌入页 viewer 对齐/自动 claim/登录态界面；`L7` 控制台「接入形态×凭据方式」二维片段选择 + 宿主示例全重写（真实闸门+JWS+no-store+超时）+ SSO 回显仅 ADMIN + 轮换立即作废按钮 + required 二次确认；`L8` 文档（docs/15 接入指南、17 换票行、18 治理表）+ 旧方案 C5d 回写 | verify **BUILD SUCCESS**（app **4346**/0/0）· 守卫 54 绿 · 契约金片 **1364** 份签字（新增 20：客户身份面/矩阵/入口规则）· OpenAPI 快照重录（identify 删除 + identityRejected）· 前端 **841/841** + type-check 0 错 + check-i18n/scan-i18n-gaps 绿 · 审计动作 5 个（sso_secret_rotated/revoked/revealed + publish_token_rotated + auth_mode_changed）· **待办**：L0 浏览器实测跨域白名单（决定 L9 frame-ancestors）与 L6 四条手工冒烟需运行环境 |
| **FS-S7** | 2026-11-23 | **部署切换（同 nginx 两静态目录）**：widget 构建 `assetsDir: embed-assets`（两套 hash 资源不撞名）；Dockerfile 额外 `COPY /frontend/dist-widget /usr/share/nginx/widget`；nginx 的 `/embed.html`（internal）与 `/embed/`（try_files → embed.html）改指挂件目录，新增 `/embed-assets/` 长缓存段，console 的 `/assets/` 与 SPA fallback 不动。**本地容器冒烟**（nginx:1.30.3-alpine 挂两目录）：`/`、`/platform/knowledge-bases`（SPA fallback）、`/embed/:channelId`、`/ragagent-widget.js`、`/embed-boot.css`、`/embed-assets/*`、`/assets/*` 全 200；embed 页无 `X-Frame-Options`（第三方 iframe 可嵌）、console 保持 SAMEORIGIN | 构建双产物绿 · 冒烟 7 条路由全 200 · 安全头差异符合设计。**未做生产冒烟**（需发版，见待办） |
| **FS-S6c** | 2026-11-23 | **建 `apps/widget`（双应用成形）**：21 个挂件独有文件 + `embed.html` + 2 个随迁测试移入；新增独立 `package.json` / `vite.config.ts`（dev 5174、产物 `frontend/dist-widget`、embed 单入口、分块口径与 console 对齐）/ 三份 tsconfig；console 收敛为单入口并加 `/embed` → 5174 代理。**共享面再上提**：`public/` 提到 `frontend/public`（两应用 `publicDir` 指向同一份），`theme.css` 入 `shared-ui`（两入口按包名导入），`ziliao.svg` / `websearch-globe.svg` 入 `shared-chat`（less 改相对引用）。挂件侧新增三根读取测试支撑（widget src + shared-chat src），两个挂件首屏守卫随迁 | 根测试 **837/837** · type-check 0 错（console + widget）· console JS 92 文件 / 12099 kB、widget JS 75 文件 / 7289 kB（console 主块 3953 kB、widget 入口 549 kB——独立构建无跨应用分块复用，体积按整包对账）· `npm ci` 干净重装复跑全绿 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S6b** | 2026-11-23 | **抽 `@ragagent/shared-chat`**：按入口依赖闭包抽取（widget 150 = 共享 129 + widget 独有 21；console 独有 241），共 **187 文件**入包（api / utils / composables / stores / views/chat 组件 / 类型 / 样式集群）。**测试守卫改为"双根"读取**：新增 `apps/console/src/testSupport/sourcePaths.ts`（`readSource` 先查 app src、回退 shared-chat src；`sourceRoots` 供扫描遍历；`srcRel` 还原相对键），扫描类守卫（`crossFaceKeyContract` / 样式守卫 / sessionArtifacts / embed 守卫）全部改吃它；mock 键、`ssrLoadModule` 路径、`@import` 断言随片对齐。**首试回退的根因已消除**：bulk 改写把 `.mjs` 用了 `@` 别名（tsx 不解析）+ 插入点落在多行 import 中间 ⇒ 改为逐文件、相对路径、锚点插入。另修两处真实缺陷：`utils/index.ts` 顶层读 `window.__RUNTIME_CONFIG__` 在 SSR 爆炸（改为 `typeof window` 守卫）；6 个共享 less 及其依赖（共 9 个样式文件）随组件入包，应用侧引用改为包路径 | 根测试 **837/837** · type-check 0 错（应用 + shared-chat）· build 117 文件、main 3328.59 / embed 196.86 kB（与 S6a 一致）· 锁 +30/-0 · `npm ci` 干净重装复跑全绿 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S6a** | 2026-11-23 | **应用主体移入 `apps/console`**：根 `frontend/package.json` 降为纯工作区根（只留编排脚本 + overrides/resolutions），应用清单/依赖/脚本迁入 `apps/console/package.json`；`src` + `public` + `index.html` + `embed.html` + vite/tsconfig/env.d.ts 整体移入（双入口暂留 console，widget 拆分见 S6c）；**产物仍输出 `frontend/dist`**（`outDir` 显式指向 + `emptyOutDir`），部署侧 Dockerfile/nginx 零改动；tsBuildInfo 落 `apps/console/.tmp`（gitignore 同步）；跨包相对路径按新深度重算；两处内联 vite 测试显式给 `root` | 根测试 **837/837** · type-check 0 错 · build 产物 **117 文件**、main 3328.59 / embed 196.86 / tdesign 514.82 kB（与 S4 逐项一致） |
| **FS-S4** | 2026-11-23 | **抽 `@ragagent/shared-ui`**：跨包 `.vue` 解析链路先拿零依赖组件打通（`exports` 直指 `src/index.ts` 再转 `.vue`，vue-tsc + vite 双绿）。入包：`PicturePreview`（TDesign `ImageViewer` 改显式 import，不再依赖宿主全局注册）、`MessageTimestamp`；同时把两个纯工具下沉 `shared-utils`：`messageTimestamp`、`sessionGrouping`（连带两个测试文件）。**留 app 的四类与理由**：`FollowUpSuggestions`（依赖 app 侧 API DTO 类型）、`ChatReferencesDrawer`（router + composable）、`ProtectedResourcePreview`（拉 `document-preview` 深链含 highlight.js）、`EmbedInputField`（embed 专用不共享）。两条源码守卫重锚（`crossFaceKeyContract` 的 B72 钉改读包内 `messageTimestamp`；`embedHistorySessionGuard` 期望 drawer 从 `@ragagent/shared-utils/sessionGrouping` 取分区函数），各配红态探针实测可红 | 根测试 **837/837** 守恒 · type-check 0 错（应用 + 3 包）· build main 3328.59 / embed 196.86 kB（较 S3 +0.05/+0.04 kB，来自显式 ImageViewer 导入）· 锁 +14/-0 · `npm ci` 复跑全绿 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S3** | 2026-11-23 | **抽 `@ragagent/shared-i18n`**：22 文件迁入包（console 7 套文案 + embed 7 套 + 两个入口 + `resolveDefaultLocale` + 4 个只依赖文案的守卫）。**关键结构决策**：console 与 embed 文案拆成 `console-locales.ts` / `embed-locales.ts` 两个模块——首版合成一个 `bundles.ts` 时构建实测共享块 515 KB → **2864 KB**（2.3 MB 后台语言包被 embed 入口拖进首屏），拆开后分块体积与 S2 逐项一致。审计工具（`localeKeyAudit` 741 行 / `memoryKeyReferences` / `localeGapScan` / `regeneratePrunedLocales` / audit action 词汇 / tdesign 映射）**留在应用侧**：它们要扫 `src/**` 并依赖业务词汇，进包会造成包依赖应用；改为消费包内 `console-locales`，写回目录与 git 载入路径改指包。另修 5 处旧路径假设（3 个 knowledge 组件测试读语言包文本、`embedLocaleSourceGuard` 读 `embed.ts`） | 根测试 **837/837** 守恒 · type-check 0 错（应用 + 包）· build 分块与 S2 一致（main 3328.54 / embed 196.82 / tdesign 514.82 kB）· 锁 +11/-0 · `npm ci` 复跑全绿 · `scan-i18n-gaps` 可跑 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S2** | 2026-11-23 | **抽 `@ragagent/shared-utils`**：新建 `frontend/packages/shared-utils`，`git mv` 四件纯工具（`storageKeys` / `activeI18n` / `api-base` / `embedBaseUrl`）入包；用**子路径导出**（`/storageKeys`、`/activeI18n`、`/api-base`、`/embedBaseUrl`）保持原导入粒度（`streame.test.ts` 对 `activeI18n` 的 vite 打桩只需改 id，不必把整个 barrel 一起打掉）。`src/utils` 同名文件删除，**33 个文件 42 处导入**改包名。零逻辑改动 | 根测试 **837/837** 守恒 · type-check 0 错（应用 + 包）· build 绿（`main-LvefVCy9.js` 3328.54 kB）· 锁文件仅 **+8 行 / -0** · `npm ci` 干净重装后复跑全绿 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S1** | 2026-11-23 | **抽 `@ragagent/request`**：新建 `frontend/packages/request`（`createHttpClient` 工厂 + 请求/响应双拦截器 + `envelope` 判定解包模块），11 项易变来源（token / 租户 / 语言 / 翻译 / 两个刷新钩子 / 换票开关 / 请求 ID / 上传上限）改构造注入；`src/utils/request.ts` 由 346 行收薄为 40 行装配适配器，**导出面与 37 个消费点零改动**。两条源码扫描守卫按新落点重锚并各配红态探针（`crossFaceKeyContract` 指向 `packages/request/src/{envelope,http}.ts`；`embedTokenRefresh` 的 `_embedRetry` / `/exchange` 判定指向包内，装配侧仍查 `refreshEmbedTokenShared`）。SSE 链路（`api/chat/streame.ts`）不在本批范围 | 新包 **18/18** · 根测试 **837/837**（app 814 + api-client 5 + request 18，fail 0）· type-check 0 错（应用 + 包）· build 绿（`main-DsdtkEsY.js` 3328.54 kB，与 S0 同体积，gzip 918.38 vs 918.40 kB）· 锁文件仅 **+11 行 / -0**（既有条目零改写）· `npm ci` 干净重装后复跑全绿 · `check-fe-contract-keys` 基线 49 无新增 |
| **FS-S0** | 2026-11-23 | **前端 workspace 化**：`frontend/package.json` 加 `workspaces:["apps/*","packages/*"]`（`apps/` 暂无目录，空 glob 被 npm 容忍；S6 建 apps 时零改动）；`packages/api-client` 纳入工作区（`node_modules/@ragagent/api-client` 软链 → `../../packages/api-client` 实测生效）；删除其受控自有锁文件（430 行）并清本地 `node_modules` 后重算，收口单一根锁。**未改源码与构建配置**：`src/api/generated.ts` 仍持相对 import（按名导入留到 apps 阶段兑现 L4）。**唯一子依赖偏差**：api-client 的 `@types/node` 由原自锁 22.20.5 变根锁 22.16.3（仍在 `^22.10.0` 内，typecheck 绿）；`typescript` 5.9.3 嵌套安装属预期（根 ~6.0.3 互不满足） | 根锁 **+325 / -0** 行（既有 443 条条目 `resolved`/`integrity` 零改写）· type-check 0 错 · 前端 **819/819** · `build-only` 绿（主包 3328 kB 不变）· api-client `typecheck` 0 / `test` 5/5 / `check:api` 无漂移（schema.d.ts 未变）· `npm ci` 干净重装后复跑全绿（本机 safe-delete 钩子需先手工清 node_modules） |
| **VO-13** | 2026-11-23 | **`ResponseEntity<?>` 显式化（零行为变化）**：mcp 10 处（`ok(Object)` → `<T> ok(T)` 泛型化，调用点自动推断）+ initialization 2 处（config 读写为 `Map<String,Object>`）+ datasource 11 处（`DataSourceResponse` / `ResourceResponse` / `SyncLogResponse` / `Map` 三个形状）。**三处保持 `?`**：`updateProvider`（成功资源行 / 异常连接结果）、`createDataSource` 与 `listDataSources`（KB 守卫错误分支是 `ResponseEntity<?>`，与成功形状不同）——两条不同形状的返回是 `?` 的正当理由，注释已就地写明。initialization 其余 8 个方法的 service 返回 `Object`，属服务层多态载荷，不在本批范围 | mcp 4 + initialization 4 + datasource 38 条金片绿 · 守卫 49/49 · 索引 367 包（无新包） |
| **VO-12** | 2026-11-23 | **收官评估（零代码改动）**：`mcp` / `datasource` / `initialization` 三域**不做 VO 化**。证据：`McpServiceResponse` 类注释自述"响应形态刻意与持久化实体分离，使响应里没有秘密成为编译期不变式"；`DataSourceResponse` 自述"数据源管理端点的响应体"；`ModelViews` 自述"契约面内映射，不吃实体"。三者都是刻意的响应专用形状，再套 VO 属机械重复（且 `McpServiceResponse` 被 `domain/service` 复用，强制搬包会让 domain 反向依赖 controller.vo，更差）。判据已写入 runbook §2「是否已经是 VO 的三条证据」 | 无代码改动；文档两条已更新 · 守卫 49/49 |
| **VO-11** | 2026-11-23 | **`vectorstore` VO 化 + 返回类型显式化**：`VectorStoreRespVo`（配置用 `retrieval/api` 形状直出）、`VectorStoreTypeVo`（含嵌套 `FieldInfoVo`）、`VectorStoreAssembler`。5 端点显式化：类型列表 / 创建 / 列表 / 详情 / 改名。**踩坑**：`FieldInfo` 实际有 **10 个字段**（`min`/`max`/`enumValues` 在文件末尾），只按前 7 个建 VO 会导致金片 `vs-types.json` 少三个键——已入 runbook 陷阱 #12。`testStoreRaw`/`testStoreById` 返回 `Map`，显式化为 `Map<String,Object>` 但不 VO 化 | 金片 3 条绿 · 守卫 49/49 · 索引 367 包 |
| **VO-10** | 2026-11-23 | **`websearch` VO 化 + 返回类型显式化**：`WebSearchProviderRespVo`（含嵌套 `ParametersVo` / `CredentialFieldMetaVo`）、`WebSearchProviderTypeVo`、`WebSearchAssembler`。5 个端点由 `ResponseEntity<?>` 显式化为具体类型：`listProviderTypes` / `createProvider` / `listProviders` / `getProvider` / `getProviders`。**`updateProvider` 保持 `?`**——成功分支返回资源行、异常分支返回连接结果 `Map`，两条形状不同，强行统一就是造假类型。`WebSearchProviderResponse` 的 secret 投影（proxyUrl/extraConfig 仅 Admin 可见）留在源 DTO | 本域金片 7 条绿 · 守卫 49/49 · 索引 365 包 |
| **VO-9** | 2026-11-23 | **`audit` VO 化**：`AuditLogListRespVo` + `AuditLogItemVo` + `AuditLogAssembler`，3 端点（租户流 / KB 活动流 / 平台流）。**关键收益**：`AuditLogListResponse.items` 原本是 `List<AuditLog>`——**实体直出 HTTP**，现改为 VO，实体不再出现在契约上（`details` 仍以 JsonNode 原样透传）。**判据修正**：audit 并非无测试，`AuditLogControllerTest`（412 行 standalone MockMvc + 服务桩）已在 HTTP 层逐字断言形状（空页 `{"items":[],"nextCursor":0}`、400/403 信封、键序），连同 `JsonContractRoundTripTest` 的审计段共同构成本批判据 | 本域测试 **53 条绿**（`AuditLogControllerTest` 18 · `JsonContractRoundTripTest` 35）· 守卫 49/49 · 索引 363 包 |
| **VO-8** | 2026-11-23 | **`auth` 管理面（B 批）VO 化**：4 个 VO + `AuthAssembler` 追加方法——`TenantMemberRespVo`（avatar 空串归一）、`TenantInvitationRespVo`（八字段空串归一）、`APIPrincipalConfigRespVo`、`APIPrincipalTestTokenRespVo`；4 端点（addMember / createInviteLink / api-principal-config GET+PUT / test-token）。**两处按判据不动**：邀请与成员的**列表**端点是 `Map<String,Object>` 包裹（`{invitations,page,pageSize,total}` / `{members,...}`），按 §2 不透明载荷不重定义；`TenantRowView` 是 L1 行视图（非纯 HTTP 形状，带 `apiPrincipalConfigValue()` 非 getter 访问器），不 VO 化 | auth 金片 75 条复跑全绿 · 守卫 49/49 · 索引 361 包 |
| **VO-7** | 2026-11-23 | **`auth` 认证面（A 批）VO 化**：11 个 VO + `AuthAssembler`——`AuthLoginRespVo`（{user, activeTenant, memberships, token, refreshToken}）、`CurrentUserRespVo`、`UserInfoVo`、`TenantRespVo`、`MembershipVo`、`UserCapabilitiesVo`、`AuthConfigRespVo`、`TokenPairRespVo`、`InvitationLookupRespVo`、`OidcConfigRespVo`、`OidcAuthUrlRespVo`；11 端点（login / auto-setup / lookup / register-by-invite / config / validate / me / oidc config / oidc url / refresh / switch-tenant）。**两处刻意保留**：`AuthLoginRespVo.user` 仍是实体 `User`（线上形状就是实体投影，换 UserInfo 会改字节）；`TenantRespVo` 的秘密字段裁剪留在 `TenantResponse.from`，装配层不判断。ops 协作者（`AuthOidcOps` / `AuthSessionOps`）响应类型随主控制器同步 | auth 金片 **75 条全绿**（7 个测试类）· 守卫 49/49 · 索引 361 包 |
| **VO-6** | 2026-11-23 | **`session` VO 化**：11 个 VO + 1 个 `SessionAssembler`——`ArtifactRespVo`、`ChatHistoryKbStatsRespVo`、`GenerateTitleRespVo`、`SessionPinRespVo`、`MessageSearchRespVo` + `MessageSearchGroupItemVo`、`SessionListRespVo` + `SessionListItemVo`、`MessageSuggestionRespVo`、`TemporaryDocumentRespVo`。**注解必须复制**：`TemporaryDocumentRespVo` 的 `@JsonRawValue`（imageRefs/metadata 是已序列化 JSON 文本）、`SessionListItemVo` 平铺 17 字段以保键序。跨域 api 形状直出：`MessageView` / `SessionView` / `LastRequestState` / `SuggestionItem`。`SteerController` 4 端点与 `MessageFileProxy`/SSE 不动 | 本域金片 **165 条全绿**（12 个测试类）· 守卫 49/49 · 索引 359 包 |
| **VO-5** | 2026-11-23 | **`model` VO 化**：7 个 VO——`ModelDetailRespVo`（含 `ModelParametersRespVo` + 嵌套 `EmbeddingParametersRespVo`、凭据映射 `ModelCredentialFieldMetaVo`）、`ModelProviderRespVo`、`ModelCredentialsRespVo`、`ModelDebugRespVo`；1 个 `ModelAssembler`。端点 7 个：createModel / getModel / listModels / updateModel / listModelProviders / credentials PUT / debug。**权限投影仍留在源 DTO**（`ModelDetailResponse.from()` 的 secrets/builtin 剥离、`withSecretsStripped()`），装配只搬运结果，故装配器不做任何裁剪。`ModelOllamaController` 6 个端点返回 `Object`，不动 | 本域金片 32 条绿（`ModelContractTest` 8 · `ModelDebugContractTest` 24）· 守卫 49/49 · 索引 357 包 |
| **VO-4** | 2026-11-23 | **`channel` VO 化**：`ImChannelRows.ChannelRow` → `ImChannelRowRespVo`、`ChannelSummary` → `ImChannelSummaryRespVo` + `ImChannelAssembler`；4 端点（create / update / toggle / listByAgent）。不动的三类：`listAll` 是手搓 `Map`（带 `agentName`，§2 裁决）、`EmbedChannelRows.EmbedChannelRow` 住 controller 包（已是响应专用对象）、其余 28 端点为 `SseEmitter` / `ObjectNode` / `MessageView` 或空体 | 本域金片 12 条绿（`ImContractTest` 含 create×4/update/toggle/list 金片 · `EmbedContractTest` · `ImFoundationContractTest`）· 守卫 49/49 · 索引 355 包 |
| **VO-3** | 2026-11-23 | **`agentmanagement` VO 化**：`AgentView` → `AgentViewRespVo`（原样保留 `@JsonPropertyOrder` 与 `creatorName` 的 `NON_NULL` 语义，`createdAt/updatedAt` 仍是 `Object` 以兼容零值常量与 `OffsetDateTime` 两形态）、`AgentListPayload` → `AgentListRespVo`，新增 `AgentAssembler`；5 个端点（list/create/get/update/copy）。`placeholders`/`type-presets`/`suggested-questions` 返回 `Map`/不透明载荷，按 §2 不动；`SkillController` 的响应类型本就是控制器内部 record，不动 | 本域金片 7 条绿（`AgentContractTest` 3 · `W5bInitializationContractTest` 4）· 守卫 49/49 · 索引 353 包 |
| **VO-2** | 2026-11-23 | **`memory` + `storage` 两域 VO 化**。memory：6 个 VO + 1 装配器，7 端点全走 VO（`MemoryListRespVo<T>` 泛型分页壳、导出 `items` 空时保持 null）；storage：4 个 VO + 2 装配器，6 端点（engine-status/engine-check/create/list/get/update），另 5 个是空体/`Map`/文件流不动。**侦察纠偏**：runbook §3.1 的 grep 只抓 `ResponseEntity<...>`，裸返回类型（`MemoryListResponse<T>` / `MemoryTopicView` / `MemoryDocView` / `MemoryConsolidationResult`）全被漏掉——已把补扫命令写进手册，并据此重估剩余域规模 | 全量 `mvn -B clean verify` 绿 **5243 / 0 / 2**（app 4280 · framework 146 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158）· 本域金片 64 条绿（memory 45 · storage 19）· 守卫 49/49 · 索引 351 包 |
| **VO-1** | 2026-11-23 | **域级 VO 改造第二域**：① `knowledge` 收尾——`FaqImportProgress` → `FaqImportProgressRespVo` + 3 个嵌套 VO，`FaqTaskStartResponse` 复用已有 `TaskIdRespVo`，新增 `FaqImportAssembler`；69 端点里最后 2 个直出 DTO 清零。② `favorite` 全量——`FavoriteRespVo` + `FavoriteAssembler`，3 端点。**踩坑**：装配器把可空嵌套列表无条件兜底成 `List.of()`，金片 `faq-progress-dryrun.json` 的 `mergeDetails:null` 变成 `[]` ⇒ 保真原则修正为"可空嵌套列表保持 null"，已入 runbook 陷阱 #11 | 全量 `mvn -B clean verify` 绿 **5243 / 0 / 2**（app 4280 · framework 146 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158）· 守卫 49/49 · 金片 1,339 键签名未变 · 三份架构索引随新包刷新 |
| **基线重测** | 2026-11-21 | 守卫修复（port-map / consumers / A20 重锚）+ R10 同级 api 放行 + `shared` 解散计划 v2 后的全量闸门 | **BUILD SUCCESS 5:23** · **5256 / 0 / 2**（framework 268 · model-runtime 286〔跳 1〕· retrieval-engine 321〔跳 1〕· agent-engine 157 · app 4224）· 守卫 49/49 · 金片 1,339 未动 |
| **P0** | 2026-11-19 | 新增 `scripts/generators/gen-package-baseline.py`，静态生成三份基线（不启动应用）：`endpoint-inventory.json`（397 条控制器映射）、`bean-inventory.json`（45 Mapper / 23 `@Configuration` / 0 `@Aspect` / `@MapperScan` 通配 / `@ConfigurationPropertiesScan` 11 包 / `spring.factories` 1 处 / `logging.level` 1 条）、`cross-domain-imports.json`（19 域、11 条跨域边、19 个域均引 contract） | `--write` 后 `--check` 三份均无变化（可复现）；守卫 48/48 绿 |
| **P1** | 2026-11-19 | 新增 `backend/app/src/test/java/com/ragagent/arch/PackageRestructureBoundaryTest`：**R-1** 跨域直连棘轮（19 域白名单，禁入对方 `repository`/`mapper`/`domain`/`service`/`controller`，基线 2 条边：`knowledge→wiki.service`、`session→agentmanagement.service`）；**R-2** 注解 SQL 精确计数（282 个方法，新增或减少都红，强制同步基线）。`ArchitectureRulesTest.MAIN` 改包内可见以复用一次性导入。四条原计划规则中三条已由既有 A7/A11/A11b/A16/A19/C10 覆盖，未重复造 | R-1/R-2 绿 · `ArchitectureRulesTest` 22 条绿 · boot 1,358 条绿 · domains 2,862 条绿（隔离目录） · 守卫 49/49 · 金片 1,339 未动 |
| **P2-1** | 2026-11-19 | `agentmanagement`：`api/AgentLookupAdapter` → `adapter/`，包声明与测试同步移动，删空 `api` 包（该域无其它契约类）；`packages.md` 重新生成（357 包）。**P2 定义修正**：全仓 19 域分层已统一，无错位目录可移；唯一语义错位是 `api/` 装 Adapter（32 个 / 11 域），故 P2 改为 `api/` → `adapter/`，原 P4 的语义纠正由本批完成 | `AgentLookupAdapterTest` 2/2 绿（**clean 后确认只跑 2 条**——增量构建会残影出旧包的 4 条）· 三份快照无变化（397/45/11）· 守卫 49/49 |
| **P2-2** | 2026-11-19 | `audit` / `model` / `wiki` / `memory` 四域各 1 个 Adapter 迁入 `adapter/`：前三者 `api` 包随之清空删除；`memory/api` 保留（`MemoryAccess` 是 session 依赖的对外入口）。顺带修 `memory` 两个 `package-info` 的过期描述——原文写 `MemoryAccessAdapter`，该类并不存在（`check-package-info-fields` 只查要素齐全，查不出"引用了不存在的类"，这类失真只能靠移动时人眼核对） | domains 主码 + 测试源集编译绿 · 三份快照无变化（397/45/11）· 守卫 49/49 · `packages.md` 357→358 |
| **P2-3** | 2026-11-19 | `mcp` / `websearch` 各 2 个 Adapter 迁入 `adapter/`，两域 `api` 包清空删除；`package-info` 随包名同步（原文已列全两个 Adapter，无失真） | domains 主码 + 测试源集编译绿 · 三份快照无变化（397/45/11）· 守卫 49/49 |
| **P2-4** | 2026-11-19 | `auth` 的 3 个 Adapter 迁入 `adapter/`，`api` 保留（`AuthUserErrors` / `CreateUserResult` 被 system 引用）。**移动暴露一条隐藏违规**：`system` 的两个 service 直接 import `auth.api.AdminUserAdapter`（具体类，字段名却叫 `adminUserPort`），原先躲在 `api` 包里，R-1 的禁入列表看不到。处置：R-1 的 `FORBIDDEN_TARGETS` 加 `adapter`，该边登记进基线（2→3 条），根治（提 `contract.auth` 端口 + `CreateUserResult` 上提）记 §11.1 第 20 条。`AdminUserAdapter` 原来靠同包可见引用 `AuthUserErrors` / `CreateUserResult`，移包后补显式 import | R-1 3 条基线绿 · R-2 282 绿 · domains 编译绿 · 守卫 49/49 · 跨域快照 11→12 条（新增 system→auth.adapter，已接受为基线） |
| **P2-5** | 2026-11-19 | `storage` 的 4 个 Adapter 迁入 `adapter/`，`api` 包清空删除。`api` 无外部引用，唯一受影响的是测试 `TenantFileStorageTest` 的 import（主码 grep 不到、测试目录才暴露——**侦察必须连 `src/test` 一起扫**） | domains 主码 + 测试源集编译绿 · 三份快照无变化（397/45/12）· 守卫 49/49 |
| **P2-6** | 2026-11-19 | `session` 的 5 个 Adapter 迁入 `adapter/`，`api` 包清空删除；`package-info` 从"等契约端口的适配层"改为列全 5 个实现 | domains 主码 + 测试源集编译绿 · 三份快照无变化（397/45/12）· 守卫 49/49 |
| **P2-7** | 2026-11-19 | `knowledge` 的 11 个 Adapter 迁入 `adapter/`，`api` 只留 `FinalizeResult`（wiki 消费收尾结果）；域外 10 个文件改 import，测试 `KnowledgeFinalizeAdapterTest` 同步移包，`KnowledgeFinalizeAdapter` / 该校验测试补 `FinalizeResult` 的显式 import（原靠同包可见）。**最大发现**：`wiki` 引用的 `knowledge.api.*` 6 处里有 5 处是 **Adapter 具体类**（`ChunkPortAdapter` / `KnowledgeFinalizeAdapter`），不是契约——`knowledge ⇄ wiki` 循环两边都是实现类直连，此前被 `api` 包名掩盖。R-1 基线 3→4 条 | R-1 4 条绿 · R-2 282 绿 · domains 主码 + 测试源集编译绿 · 守卫 49/49 · 跨域快照 12→13 条 |
| **P2 收官** | 2026-11-19 | 全量闸门暴露两处移动副作用并修复：① `wiki` 两个文件 `knowledge.adapter.*` 的 import 顺序（spotless，`adapter` 应在 `api` 前）；② A7 裸 JDBC 白名单里 `auth.api.TenantStorageQuotaAdapter` 类全名随移动失效（改 `auth.adapter.*`）。两处都是"按类全名/文本顺序记录"的守卫在包移动后的必然漂移，**P3 搬类名前必须按同样清单先搜一遍** | **`mvn -B clean verify` 绿：5257 / 0 / 2**（contract 12 · platform 262 · retrieval 286 · model-runtime 320 · agent-engine 157 · domains 2862 · boot 1358）· 守卫 49/49 |
| **P3-0** | 2026-11-19 | **解 `knowledge ⇄ wiki` 双向实现类直连**（P3 前置）：新增 4 个契约——`contract.knowledge.ChunkPort`（4 方法）、`KnowledgeFinalizePort`（1 方法）、`contract.wiki.WikiIngestPort`（1 方法）、`WikiKnowledgeFinalizer`（1 方法，原在 `wiki.service`）；上提 2 个类型——`FinalizeResult`（`knowledge.api` → `contract.knowledge`）、`WikiEnqueueResult`（`wiki.support` → `contract.wiki`）；4 个实现类补 `implements`，9 个调用方改注入端口。**R-1 基线 4 → 2 条**（循环四条边同时消失），跨域快照 13 → 10 条，port-map 41 → 44。实施踩到三处：① 类型名批量替换误伤 wiki 域内对 `WikiIngestService` 的 28 处使用（域内应继续用具体服务，只有 knowledge 侧换成端口）；② `enqueueWikiIngest` 的 `tenantId` 实际是 `long`，端口签名按 `String` 写会编译失败；③ `WikiIngestService.PendingBatch` 是嵌套类，删 import 后需显式导回 | **`mvn -B clean verify` 绿：5257 / 0 / 2** · R-1 2 条基线绿 · R-2 282 绿 · 守卫 49/49 · 金片 1,339 未动 |
| **P3-1** | 2026-11-19 | **示范批：`WikiPageLinkOps`(246) → `WikiPageLinkService`**（`@Service`，构造注入 `WikiPageRepository` + `ObjectProvider<WikiCrossLinker>`，不再回引父服务）。关键不是"提升为 Bean"，而是**先拆双向调用**：`injectCrossLinks → 父类.updateAutoLinkedContent → removeInLinks` 是真实回环；把 `updateAutoLinkedContent` 的**实现**搬入 link 服务（`WikiPageService` 接口方法保留在父类做委托），`removeString` 静态工具随迁，父类摘掉已无使用点的 `crossLinker` 依赖（构造参数 8 → 7，避免卫生预算 +1）。影响 6 个文件（含 2 个测试的类名引用），行为零变化 | **`mvn -B clean verify` 绿：5257 / 0 / 2** · `WikiPageServiceTest` 52 条绿 · 守卫 49/49。**示范结论**：单协作者约 1 小时；`wiki` 剩余 13 个协作者须逐个确认是否也有双向调用 |
| **P3-2** | 2026-11-19 | `wiki` 两个**纯依赖**协作者改构造注入（轻量改法，不提升 Bean）：`WikiPageFolderSupport` → `(WikiFolderRepository, WikiPageRepository)`、`WikiPageLinkRepair` → `(WikiPageRepository)`；父类 `new` 时传窄依赖，**构造参数仍 7 个**。**方法论修正**：回引清单必须按 `new X(this)` 扫，按类名后缀统计会①混入接口（`WikiDedupSupport` 是端口）②漏掉 `*Phase`/`*Dedup`/`*Repair` 命名。实测全仓 **70 处**回引：wiki 16 · mcp 12 · datasource 11 · memory 10 · im 7 · auth 6 · session 6 · knowledge 4 | 全量绿 5257 / 0 / 2 · `WikiPageServiceTest` 52 条绿 · 守卫 49/49 |
| **P3-3** | 2026-11-19 | `WikiIngestService` 的 4 个协作者改构造注入：`SettleOps` → `(deadLetterRepo, knowledgeFinalizer, pendingRepo, queueOps)`、`PageOps` → `(crossLinker, wikiService)`、`IndexOps` → `(llm, wikiService)`、`ExtractDedup` → `(dedupSupport, llm, wikiService)`；`cleanupScope()` 改 `WikiCleanupScope.open()` 静态工厂。装配顺序两处调整（`queueOps` 提到 `settleOps` 前、`llm` 提到 `indexOps`/`extractDedup` 前），顺序错会拿到 null。**wiki 收口**：回引 **17 处 → 已消 10 / 保留 7**，保留的按方案 §7.2 三分类判据（编排阶段 4 · 运行态状态 1 · 父类真实业务 2） |
| **P3-4** | 2026-11-19 | 再消 3 处：`WikiIngestLlmSupport` 抽 `LlmWarmupState`（单飞锁 / 预热标记表 / 回收线程，父类与协作者**共享同一实例**——两份单飞锁等于单飞失效）；`MapPhase` / `ReducePhase` 改依赖新增的 `WikiIngestStageContext`（7 字段 + 2 个薄查询），handler 只负责装配。**wiki 最终收口：17 处 → 13 消 / 4 留**。`run` / `finalize` 不搬的理由：它们需要 `newWikiBatchContext`（150 行批次上下文**工厂**）与 `scheduleFollowUp`，把工厂塞进"依赖容器"会让 context 从 40 行涨到 150 行，等于 god class 换名；`RunSupport` 是编排者，持有工厂能力属其职责 | 全量绿 5257 / 0 / 2 · domains 2862 条绿 · 守卫 49/49 |
| **P3-5~10** | 2026-11-19 | 其余域按同一判据推进：mcp 3（`OAuthDiscovery` / `McpUsageInstructionsOps` / `McpServiceCrudOps`）· memory 5（3 个 store 直接注入 mapper，探测状态随 store 迁走）· datasource 4（`FeishuTransport` + 3 个 service 协作者）· auth 4（3 个 `Tenant*Ops` + `UserSessionOps`）· embedchannel 2 · im 3（`FeishuCallbackOps` / `ImSessionResolver` / `ImQaRequests`）· session 5（`MergeParentOps` / `Plugin*Ops` / `SessionQaFallback` / `QaWebSearchParams`）· agenttools 1 · knowledge 1（`FaqValidateOps`） | 每批 `mvn -B clean verify` 绿 · 守卫 49/49 |
| **P3 收口** | 2026-11-19 | **回引 62 处 → 已消 40 / 保留 22**。保留的 22 处按方案 §7.2 五分类：父类真实业务 11 · 业务链 4 · 编排工厂 2 · 运行态状态 2 · 超参数量 1 · 传 `this` 即等价 2。过程中修正两处统计口径：① 回引要按 `this.x = new Y(this)` 扫（`throw`/`return new Y(this)` 是误报）；② 原始总数 62 = 已消 40 + 保留 22，此前"全仓 49 处"是改造中期的剩余量 | 全量绿 5257 / 0 / 2 · 守卫 49/49 |
| **P4-5** | 2026-11-19 | **retrieval 契约归位 13 个**：`contract.retrieval` 的端口 / 索引引擎 / 向量索引存储 / 异常 / 工具移到 `retrieval/api`；**4 个必留**（`SearchParams` / `SearchResult` / `SearchTarget` / `RetrieveGraphRepository`）——它们被 contract 内其他包（`agent` / `session` / `knowledge` / `model` / `pipeline`）或 platform 的 mixin 引用。**新判据**：移动前必查**两类**引用——① 保留类型是否引用待移类型；② **contract 其他包是否引用待移类型**（后者这次才发现：`contract.agent` 依赖 `contract.tool` / `contract.retrieval`，`contract.pipeline` 是隐藏枢纽，引用了 7 个此类类型）。副作用：`contract.model ⇄ contract.retrieval` 的包级 SCC 消失（5 → 4 组）；`check-json-key-case.py` 的冻结面按包路径登记，需同步新路径 | 全量绿 5257 / 0 / 3 · 守卫 49/49 · SCC 5 → 4 组 |
| **P4-4** | 2026-11-19 | **引擎面归位第一批**：`contract.vectorstore` 的 8 个类型（查找端口 / 视图 / 引擎类型 / 必填字段 / 地址字段）移到新建的 `retrieval-engine/retrieval/api`；**只留 `ConnectionConfig` / `IndexConfig` 在 contract**。流程验证出四条：① 移动前必查"保留类型是否引用待移类型"，否则 contract 反向依赖引擎；② `domains → retrieval-engine` 需加 pom 依赖并同步 `check-module-graph.py` 矩阵（蓝图 5.2 允许，且 retrieval 不依赖 domains，不成环）；③ 新包必须有 `package-info.java`（D3 守卫）；④ 跨模块改 import 后 spotless 要对**每个**受影响模块分别 apply。**结构性障碍已确认**：`ContractJsonMixins` 系列 1274 行 / 12 文件 / 单个类引用 52 个契约类型——platform 必须认识所有契约类型，所以归位只能是"形状留 contract、接口移引擎" | 全量绿 5257 / 0 / 3 · 守卫 49/49 · 模块矩阵新增 domains→retrieval-engine |
| **S6** | 2026-11-20 | **模块合并：7 → 6**（`domains` + `boot` → `app`）。两步：① `domains` 改名 `app`（3409 个文件随目录走；39 个守卫脚本、4 份基线 JSON、模块矩阵、2 个生成器同步）；② `boot` 整体并入（128 个源文件按相同相对路径迁入，17 个装配类落 `app/config/`，启动类落 `app/` 根，1358 条测试并入）。`app` 成为组合根与可执行 jar：并入 boot 的 4 个构建插件（resources/boot/surefire/exec-guards），依赖补 `agent-engine`（主编译 + test-jar）、actuator、springdoc、servlet/validation API。**四处必须同步的登记**：`MISPLACED_TEST_ALLOW` 加 5 条（原 boot 的集成测试按被测包组织）、`capability-kinds.json` 不含 `config`（装配包不是业务域，`gen-domain-index` 加 `INFRA_PACKAGES` 排除）、README 与 `check-doc-truth.py` 的模块数锚点改成「六个」、16 份文档的 `boot/src/` 路径改 `backend/app/src/`。**两处测试对 cwd 的假设必须改**：`surefire` 工作目录钉仓库根后，`Path.of("src/main/java/...")` 要加 `app/` 前缀；`Path.of("..")` 推导仓库根要改为向上查找（同时含 `contract/` 与 `app/`） | 全量绿 **4220 + 321 + 286 + 157**，0 失败 · 守卫 49/49 |
| **P4-3** | 2026-11-19 | **消逆级依赖 6 处**（基础域反向依赖业务域契约）：① `MemoryConfig` → `contract.tenant`——它本就存在 `tenants` 表的 jsonb 列，放 `contract.memory` 是历史错位（`TenantConfigOps` 已 import 6 个 `contract.tenant.*` 配置类，此举纠正不一致）；② `KnowledgeBaseProvisioner` → `contract.tenant`（"租户开通知识库"属租户生命周期）；③ `DocReaderAdminPort` / `ParserEngineCatalogPort` → `contract.settings`（外部解析服务的管理端口，`settings` 本就是系统设置契约；`DocReaderParsePort` 被 4 个域用，留 `contract.doc`）；④ 新增 `platform.web.AcceptLanguages`（纯 header 解析 + `zh-CN` 兜底），auth 不再依赖 `contract.wiki`。**余 3 处保留**：`KnowledgeBaseFacts/Gateway`（auth 的 API Key 校验、audit 的名称展示）与 `RetrieveGraphRepository`（系统统计）——都是"跨域只读查询"，属授权/审计固有需求，搬包只会换位置。实施踩坑：javadoc `-Werror` 抓到 6 处 `{@link}` 断链（类移包后简单名失效），需改全限定；`localeOrFallback` 少了 `zh-CN` 兜底会导致金片 `ct-kv-get-prompt-templates` 退回英文原文 | 全量绿 5257 / 0 / 2 · 守卫 49/49 · 跨域快照 9 条不变（这几条是 contract 引用，不进 R-1） |
| **P4-2** | 2026-11-19 | `session → agentmanagement` 从 6 处压到 4 处：`TagScope` 从 `AgentSuggestedQuestions` 内部 record 上提到 `contract.agent`；新增 `contract.agent.AgentSuggestionPort`（1 方法，**返回 JSON 文本**——契约模块不引 Jackson），`CustomAgentService implements`，`MessageSuggestionService` 改注入端口、`parseCandidates` 改为接收文本。**两处约束冲突**：`AgentConfigJson`（补默认值工具，带 Jackson）两次下沉均被拦——`contract` 零第三方依赖、`platform` 的 C8 守卫禁业务词文件（`Agent`）。故它保留在 `agentmanagement.service.config`，R-1 基线仍 **1 条**（`session -> agentmanagement.service`，仅剩 4 处静态调用）。`MessageSuggestionService` 触碰 600 行红线，压缩两处 `if` 后回到 598 | 全量绿 5257 / 0 / 2 · R-1 1 条绿 · 守卫 49/49 · 跨域快照 10 → 9 |

| **WPQ** | 2026-11-23 | **质量硬门批**：安全头三件套（nosniff/SAMEORIGIN/no-referrer，已有头不覆盖）+ Checkstyle 嵌套硬门（if/for/try max=2，validate 拦截零抑制，26 处存量修复）+ 方法长度棘轮 150→80（基线 170 条）+ 参数数量棘轮 >7（基线 86 条）+ 50 守卫登记；CORS 通配+凭证登记 HANDOFF §11.1 #21 | verify 4282/0/0 · 50 守卫全绿 · 反向验证探针红/删后绿 |
| **W1** | 2026-11-23 | **统一路由策略拦截器**：RbacInterceptor(381行)+APIKeyGateInterceptor(56行) 合一 `config/route/RoutePolicyInterceptor`；RbacRules/RbacRoutePolicies(375条)/APIKeyRouteAuthorizer/APIKeyRoutePolicies(291条)/APIKeyRoutePolicy 全 git mv 至 config/route；两表 registerAll 参数名保持 rbac/a，**375+291 行规则文本零改动**。**P5 实证**：TenantRole/APIKeyScopeContext/TenantAPIKeyScope/APIKeyCapability/APIKeyScopeType **全部无法迁出 framework/tenant**（迁 auth/api 会成 audit⇄auth、auth⇄storage 包级环），终态=执行器搬走、词汇面留守；DeniedAuditor 静态注册点拆 `framework/web/DeniedAuditorRegistry` 防 audit⇄config 环；API-Key 覆盖面语义必须保留原 Gate path patterns 判断 | verify 4287/0/0 · 50 守卫全绿 |
| **W2** | 2026-11-23 | **OpenAPI 快照门**：OpenApiExportTest 导出 /v3/api-docs（300 路径/242 schema）与入库快照逐字比对，drift 即红，-Dcontract.refresh=true 重录；target/openapi.json 供前端类型生成消费 | 快照 drift 实测红/恢复绿 |
| **W3** | 2026-11-23 | **VO id 口径收敛**：9 个 VO id 改 String（TenantResponse/TenantRespVo/SystemSettingResponse/AuditLogItemVo/TenantInvitationResponse/TenantInvitationRespVo/TenantAPIKeyResponse/TenantAPIKeyCreateResponse/FaqEntryRespVo）+ 前端 7 处 id:number→string；掩码正则扩展适配 string 形态；**前端 21 处三层收尾**（store/组件/API 统一为 string——localStorage 存取天然 string 实证，后端数值协议字段边界显式 Number() 转换） | verify 4288/0/0 · 50 守卫全绿 · 前端 type-check 0 错 |
| **W4** | 2026-11-23 | **分布式锁统一端口**：framework/concurrent/DistributedLock+RedisDistributedLock（tryLock 返回 LockHandle，close 时 Lua 比对 token 后 DEL 防误删他锁；renew 续期；markOnce 去重/选主）；6 处自写 setIfAbsent 全迁移（构造器签名不变内部 new RedisDistributedLock）；FinalizeLock 的 token 无关 DEL 缺陷由统一端口修复（含 TTL 到期不误删新锁回归测试） | verify 4292/0/0 · 50 守卫全绿 · 锁单测 4/4 |
| **W5** | 2026-11-23 | **前端类型生成**：frontend/packages/api-client 自洽（generate.mjs→schema.d.ts 300路径/242schema + check-drift.mjs drift 即红 + createApiClient Bearer/Locale 中间件+ApiResponse 解包+SSE 透传 + 5 单测绿）；主应用试点锚点 `frontend/src/api/generated.ts` 单一入口；拍板 A 孤岛包（workspace 化推迟），双应用终态约束写进方案 | typecheck 0 错 · 单测 5/5 · 前端 819 测试全绿 |
| **W6** | 2026-11-23 | **D2 量化拍板 C+**（非 RLS 全量批）：无真实越权漏洞——检索面 ChunkAccessGuard 强制 kb.tenant_id==当前租户校验（embeddings 无 tenant_id 列，kb 级隔离设计如此）；启动恢复/超时清理由 ApplicationReadyEvent 系统调度属有意全局通道；B1 无处可补、A 收紧 fail-open 会误伤正常业务故不选。**系统通道显式化**：3 个维护类补 Javadoc 声明 + TenantFilterGuard 系统通道段 + HANDOFF §11.1 #22（若将来做 RLS 必须走 'system' 哨兵） | verify 4292/0/0 · 50 守卫全绿 |
| **FF** | 2026-11-23 | **fail-fast 闸门优化**：guards+spotless 从 verify（测试之后）前移 process-test-classes（测试运行前）；静态面 `mvn process-test-classes` 仅 ~75s，探针 6.6s 即被棘轮拦截；新工作流=先静态面→增量测试→全量 verify 仅最终验收 | verify 4292/0/0 · 50 守卫全绿 · fail-fast 实测生效 |
| **FS-预研** | 2026-11-23 | **前端拆分预研**：widget 构建期已是独立 vite 入口（embed.html 非待拆 SPA 路由），拆分实质=包管理拆分+共享面抽 packages/*；迁移 S0~S7（先抽 packages 再建 apps）；§8 测试验证方案 L1~L6（后端金片仅反向保障，前端单测迁移 819 用例对账+type-check 双锚+构建产物+api-client 双消费+部署手工冒烟，无 e2e 不新建套件）；守卫 FE_DIRS 锚点同步清单 | 方案文档落盘待评审实施 |
| **C-拍板** | 2026-11-23 | **C 端账号按蓝图 D21 独立体系**（passport+customer 两表，不合并 users 加 kind——合一方案已否决）；users 员工语义纯净/RBAC 不混淆；widget 代客登录与 IM 绑定指向 customer；宿主不可读客户私人记忆 | 拍板记录于 WP3 文档「C 端账号体系拍板」节 |
| **RLS-PR0** | 2026-11-26 | **租户插件 + RLS 基线与分类守卫**：57 表分类单一事实源 + `check-tenant-table-classification.py`（F1 覆盖/F2 列一致/F3 注册表双向棘轮）；`customers` 补进 `TENANT_TABLES`；Mapper 方法级 `tenant_id` 清单 201 条与读数落盘 [基线文档](plans/tenant-plugin-rls-baseline-2026-11-26.md) | 守卫 **54/54**（四项红态探针实测可红）· `TenantFilterGuardTest` 7/7 · verify **5316/0/2**（app 4354）· 金片 1366 未动 |
| **RLS-PR1** | 2026-11-26 | **expand schema + 写入路径填值**：V11 给五表加 `tenant_id` 与 `(tenant_id, 业务键)` 索引；回填 NULL/跨租户冲突即中止；五条写入路径从权威父行填值（详见 §5.0 RLS-PR1 行与基线文档 §9） | 临时真 PG 库 V1~V11 回填与冲突探针通过（库已清理）· 定向 46/46 · 守卫 54/54 · 全量 verify **5320/0/2**（framework 145 · model-runtime 333〔跳 1〕· retrieval-engine 326〔跳 1〕· agent-engine 158 · app 4358）· 金片 1366 未动 |
| **RLS-PR2** | 2026-11-26 | **数据库身份绑定 + 系统通道**：租户感知 DataSource（借出绑定/归还清理/事务内重绑）+ 系统作用域与 `@IgnoreTenant` 切面 + 44 条用途清单守卫；首批 D 类表仓储与调度/恢复通道显式化（详见 §5.0 RLS-PR2 行） | 定向 36/36 · 守卫 54/54 · verify **5335/0/2**（app 4363）· 金片 1366 未动 |
| **RLS-PR3** | 2026-11-26 | **角色 + FORCE RLS + 策略**：三角色/策略函数/57 表 FORCE/五列 NOT NULL/授权；配置拆 app 与 owner；启动角色断言；RLS 守卫 + 真 PG 隔离测试（详见 §5.0 RLS-PR3 行） | 真 PG 6/6 · 守卫 55/55 · verify **5341/0/2**（app 4369）· 金片 1366 未动 |
| **RLS-PR4** | 2026-11-26 | **TenantLine 共存（默认 off）**：注入器/处理器/共享目录清单/插件链首位；渲染矩阵与缺上下文 fail-loud 测试（详见 §5.0 RLS-PR4 行） | 矩阵 10/10 · 守卫 55/55 · verify **5351/0/2**（app 4369）· 金片 1366 未动 |
| **RLS-PR4.5** | 2026-11-26 | **TenantLine 启用前置**：启动/调度路径系统通道与逐租户作用域；主配置默认 auto、测试 profile off；修复 `off` 被 YAML 解析为 false 导致误开（详见 §5.0 RLS-PR4.5 行） | 启动冒烟 1/1 · 守卫 55/55 · verify **5352/0/2**（app 4370）· 金片 1366 未动 |
| **RLS-PR5a** | 2026-11-26 | **PR 5 验证底座**：真 PG 整机共存测试 + system 作用域守卫豁免（详见 §5.0 RLS-PR5a 行） | 共存 2/2 · 守卫 55/55 · verify **5355/0/2**（app 4373）· 金片 1366 未动 |
| **RLS-PR5b-1** | 2026-11-26 | **knowledge 第一刀**：KB 列表去重复租户条件与参数（详见 §5.0） | 定向 35/35 · 守卫 55/55 · verify **5355/0/2** |
| **RLS-PR5b-2** | 2026-11-26 | **knowledge 第二刀**：KB 按 id 查询去租户条件与参数（详见 §5.0） | 定向 261/261 · 守卫 55/55 · verify **5355/0/2** |
| **P0-1** | 2026-11-26 | **MCP 建连租户作用域**：`McpClientManager` 在提交线程捕获快照，建连虚拟线程经 `runForTenant` 进入目标租户 `TenantScope`（连接/初始化/失败清理同域）；OAuth 缺租户在建连前失败，非 OAuth 放行；未改 Repository、未用 `@IgnoreTenant` | `McpConnectScopeTest` 4/4 · 既有 MCP 11/11 · 全量 verify **5361/0/2**（app 4379）· 守卫 55/55 |
| **P0-2** | 2026-11-26 | **MCP 预加载租户作用域**：`McpTooling.prepare` 在提交线程捕获快照，虚拟池执行体经 `preloadSnapshot` 按目录租户进入 `TenantScope`；metadata/approval 路径判为 `SAME`（`ActPhase` 已包裹），未改其代码 | `McpPreloadTenantScopeTest` 2/2 · 全量 verify 见本批读数 · 守卫 55/55 |
| **P0-3** | 2026-11-26 | **memory 作用域**：客户记忆擦除加租户一致性 fail-fast（上下文≠目标租户时数据库访问前失败）；后台抽取判为 `SAME`（scope 由同一 payload 构造，`valid()` 早退），未改代码；未删 SQL、未加 `@IgnoreTenant` | `CustomerMemoryErasureAdapterTest` 3/3 · `*Memory*Test` 355/355 · 全量 verify 见本批 · 守卫 55/55 |
| **P0-4** | 2026-11-26 | **channel 启动外路径**：回调反查租户改用窄系统通道 `getByIdAny`（登记 purpose）；配置刷新在广播线程先解析渠道行、再 `runInChannelTenant` 进入渠道租户执行起停；Embed 路径登记 `BLOCKED` 留 P0-5 | `ImChannelTenantScopeTest` 2/2 · IM/channel 295/295 · 系统通道 52 条 · 全量 verify 见本批 · 守卫 55/55 |
| **P0-5** | 2026-11-27 | **Embed 预认证 + 其余域分类**：`EmbedChannelRepository.getById` 标窄系统通道（归属仍由 Java 侧 `getOwned` 校验）；customer/auth/agentmanagement 逐条分类，未发现可复现不一致，未改语义 | `*Embed*Test` 69/69 · 系统通道 53 条 · 全量 verify 见本批 · 守卫 55/55 |
| **P0-6** | 2026-11-27 | **P0 汇总裁决与 P1 交接**：P0-0~P0-5 逐路径分类与修复汇总；明确未证明项（OAuth lease、共享 Agent、customer 并发回读、Embed 业务链）；给 P1 列出 pgvector 入口、HNSW/fallback C/G 待测点、DatabaseQueryTool/SqlGuard、非 MyBatis 访问清单与真 PG 基座 | 台账见 `tenant-scope-consistency-evidence-2026-11-26.md` §9 · 全量 verify 与守卫读数见本批 |
| **P1-1** | 2026-11-27 | **pgvector / DatabaseQueryTool 审计**：pgvector 检索 raw JDBC 无 tenant 谓词、依赖 KB 授权范围 + RLS（TenantLine 不生效，dev 超级用户时无兜底）；DatabaseQueryTool 复用 app 角色的 JdbcTemplate，无只读/超时，写权限仅靠 SqlGuard；列 12 个 JdbcTemplate 文件清单；本批未改代码 | 全量 verify 与守卫读数见本批 |
| **P1-2** | 2026-11-27 | **pgvector 检索租户谓词**：`PgVectorRetrieveRepository` 在上下文存在时给 raw JDBC 检索追加 `tenant_id = ?`，无上下文保持原 SQL；未动写/复制路径（PR1 已收紧）；`DatabaseQueryTool` 只读 DataSource 留 P1-3 | `PgVectorRetrieveRepositoryTenantTest` 2/2 · 全量 verify 见本批 · 守卫 55/55 |
| **P1-3** | 2026-11-27 | **DatabaseQueryTool 只读 + 超时**：执行器连接级 `READ ONLY` + `setQueryTimeout(10s)`，finally 恢复标记；非 SELECT 在 JDBC 层被拒；独立 `ragagent_tool` 账号留部署批 | `AgentToolBackendsDbTest` 7/7（新增 1）· 定向 22/22 · 全量 verify 见本批 · 守卫 55/55 |
| **P1-4** | 2026-11-27 | **工具只读连接**：`ragagent.tools.db.*` 配置齐全时建独立 `ragagent_tool` Hikari 池（readOnly=2 连接）并包 `TenantAwareDataSource`，`AgentToolBackends` 可选注入、缺失回落主模板；真 PG `SET ROLE` 证明 READ ONLY 事务可查不可写、越权表无权限；部署变量与 `ALTER ROLE` 片段入 env 模板 | `ToolRoleReadOnlyPostgresTest` 1/1 · 全量 verify **5373/0/2**（app 4389）· 守卫 **55/55** |
| **P1-5** | 2026-11-27 | **白名单卫生守卫**：`TenantFilterGuardWhitelistTest` 逐条核对 73 条白名单（方法存在 + WHERE 无 tenant_id），实测 **0 死条目**，未删除；类注释标注该守卫 | 守卫测试 1/1 · `TenantFilterGuardTest` 8/8 · 全量 verify 见 P1-4 批次 |
| **P0-7** | 2026-11-27 | **OAuth lease 作用域证据**：`OAuthLeaseTenantScopeTest` 覆盖刷新失败路径，断言 lease 获取/释放同租户、退出恢复；Embed/共享 Agent/customer 并发回读登记待补（无 harness） | 定向 1/1 · 全量 verify 见 §10.7 批次 · 守卫 55/55 |
| **OSR** | 2026-11-26 | **Ops/Support 命名收口与回引分类收口**（方案 ops-support-back-reference-remediation-2026-11-26）：B1~B10 全批落地——Memory 三协作者窄依赖化+MemoryUsageWriter 外提；Auth OIDC/会话端点归位双控制器+UserSessionService 正向化；Embed 渠道三面拆三控制器+EmbedChannelSupport；Wiki 四控制器去转发+WikiRequestSupport 拆 Binder/ErrorMapper；DataSourceSupport 解散三件+FeishuSupport 拆三协议件+MilvusCollections 提取；Session/RAG 插件十类正名；MCP 管理端点去转发+OAuthProtocolState 共享协议态；model-runtime RemoteApiClientContext（四协作者改窄依赖，per-config 生命周期保持）；retrieval Hybrid 三协作者+Milvus/ES 六类正名（六冻结引擎逐项未动）；B10 FileOps/DocChunk/Port.Ops/ApiResult 正名+LangfuseTestSupport 迁 testFixtures。**保留回引台账**：WikiIngestRunner（编排工厂）/WikiPageRevisionService/WikiPageViewService（父类真实业务）/FaqImportBatchService（导入生命周期链）/SessionQaResolution（五子协作者装配）/DataSourceSyncExecutor（9 成员）/ES V7V8 四类（volatile idField）/AgentSuggestedQuestions（getAgentById 业务链）/ImStreamPipeline+ImQaRunner（inflight 运行态）。**显式例外**：六冻结引擎 14 类；EmbedChannelSupport/McpControllerSupport 为本批新建共享 HTTP 件（章程注释钉住范围） | 见批次验证各条；终态 verify 见最终行；logger 名漂移（观测面，消息/级别不变）：switch-tenant WARN（→UserSessionService）、multi-store retrieve WARN ×2 与 resolve store engine（→HybridStoreGroupRouter）、Milvus 集合日志 ×5（→MilvusCollections）、memory touch/promote WARN（→MemoryUsageWriter / MemoryCatalogService）、LLM Usage（→RemoteApiClientContext，已在 B8 披露）；I-2 端口拆窄已落地：EmbedSessionCatalogPort 10 → GatePort 3 + LifecyclePort 7，contract-shape 基线条目删除 |


> 历史批次（v0.3.0~v0.11.x，含 P/R/L/M/H/K/X/Q/B269 系列）全部在归档 `handoff/archive/HANDOFF-v0.10.x-2026-11-19.md` §12；追溯用 `git log --grep`。

## 13. 文档地图与归档

| 文档 | 用途 |
|---|---|
| `HANDOFF.md`（本文） | **唯一指挥面**：本次重构的目标 / 批次表 / 纪律 / 环境 / 结构地图 |
| `docs/internal/plans/backend-package-restructure-2026-11-19.md` | 上一阶段方案：边界、五批判据、搬家风险清单、为何不做包名对齐 |
| `docs/internal/plans/shared-dissolution-execution-2026-11-21.md` | **当前主线**：`shared` 解散执行计划（153 个业务词汇的唯一归属总表 · 6 个 WP · 守卫平移清单） |
| `docs/internal/plans/frontend-split-prework-2026-11-23.md` | **当前主线（前端拆分实施）**：console/widget 双应用预研（共享面矩阵 · S0~S7 迁移 · §8 测试验证 L1~L6 · 拍板 P1~P4） |
| `docs/internal/plans/sa-token-migration-2026-11-22.md` | WP3 Sa-Token 计划（已评审拆分为 W1 已做 + 3-B 缓做）+ **C 端账号体系拍板**节（D21 独立体系） |
| `docs/internal/plans/c-end-customer-domain-2026-11-23.md` | **C 端客户域方案**：passport/customer/customer_im_binding 三表 · 主体 `customer` · 记忆隔离边界 · C0~C5 分批 |
| `docs/internal/plans/quality-gates-and-security-headers-2026-11-23.md` | WPQ 质量硬门批方案与执行台账（已收官） |
| `docs/internal/plans/frontend-type-generation-w5-2026-11-23.md` | W5 前端类型生成方案与收官台账（含 packages/ 落点拍板 A + 双应用终态约束） |
| `docs/internal/plans/w6-rls-quantify-first-2026-11-23.md` + `w6-d2-quantification-report-2026-11-23.md` | W6 RLS 量化先行方案 + D2 核查报告（C+ 结论；2026-11-26 起由下方方案解挂） |
| `docs/internal/plans/tenant-plugin-rls-remediation-2026-11-26.md` | **当前主线**：租户插件 + PostgreSQL RLS 双层隔离方案（57 表分类 · 分批 PR 0~最终） |
| `docs/internal/plans/tenant-plugin-rls-baseline-2026-11-26.md` | RLS PR 0 基线：分类守卫、73 条白名单族别、Mapper 方法级清单与读数 |
| `docs/blueprint/architecture-blueprint.md` | 未来架构蓝图（只作参考，本次只抽取分包一项） |
| `docs/internal/handoff/archive/HANDOFF-v0.10.x-2026-11-19.md` | v0.10.x 全文快照（v0.5.0~v0.11.x 全部逐批记录、各专项明细与否决理由） |
| `docs/internal/handoff/archive/HANDOFF-v0.2.0-2026-10-16.md` | v0.2.0 全文（结构规范 / 方法论全量 / 逐批记录） |
| `docs/internal/handoff/archive/HANDOFF-v0.1.0-2026-10-13.md` | v0.1.0 全文（远古追溯） |
| `docs/internal/handoff/records/batch-records.md` | v0.1.0 早期逐批记录（~B110） |
| `docs/internal/plans/java-remediation-plan-2026-10-13.md` | 上一阶段整改方案（目标结构 / 状态所有权的出处） |
| `docs/internal/plans/java-remediation-implementation-plan-v2-2026-10-16.md` | 上一阶段 v0.3.0 执行计划（P/R 批次细节） |

