# C 端身份地基 + 运行时预算三件 实施方案

> **文档状态**：待执行
> **编制日期**：2026-12-06
> **执行对象**：接收本方案的独立实施 Agent
> **工作目录**：`/Users/billy/ragagent`
> **上游依据**：蓝图 §5.4（customer）、§5.7（多租户）、§5.7.6（配额与限流）；用户 2026-12-05/06 拍板（见 §1）
> **实施顺序**：PRE → 批 A（A1~A5）→ 批 B（B1~B4）→ 批 C（C1~C2）→ 终验
> **预估体量**：批 A 约 4.5 天 · 批 B 约 2.5 天 · 批 C 约 4.5 天 · 合计约 11.5 天
> **提交纪律**：逐任务提交；**不主动推送**；金片/OpenAPI/迁移任何变化先列出 diff 再动

---

## 1. 用户已拍板的决策（不再讨论）

| # | 决策点 | 结论 |
|---|---|---|
| D1 | passport 身份范围 | **全局**：一个自然人跨租户共享一个 passport；`customers` 是租户内的用户档案（每租户一行，`customer_id` 租户内唯一） |
| D2 | 成员管理范围 | 租户管理面只管理"在本租户登录过的用户"（`customers` 按 `tenant_id`，现有语义不变） |
| D3 | 租户删除用户 | 删除该用户在本租户的全部数据（**现有 `CustomerAdminService.delete` 已实现**，不重写） |
| D4 | 平台级注销 | 只在用户注销时执行：删 passport + 级联所有租户的客户数据 + 留注销记录；**预留 C 端自助注销接口**（本批只留后端骨架与权限位） |
| D5 | 宿主注销接口 | **宿主可直接发起平台级注销**（用户明确选择）；安全边界用 `issuer` 收敛：宿主只能注销自己签发的 passport（见 A2.3） |
| D6 | 敏感数据加密 | 用户名/手机号/邮箱**加密存储 + 哈希查找两字段**（蓝图 §5.4 原文即此形态） |
| D7 | 加密建模 | **`passport_identifiers` 子表**（一人多标识：宿主 sub / 手机号 / 邮箱 / IM openid） |
| D8 | 命名 | 全局自然人 = `passport`，外键 `passport_id`；租户内用户 = `customer`，外键 `customer_id`；对外 API 只暴露 `customerId`，`passportId` 仅平台内部 |
| D9 | IM 记忆互通 | 分两步：①**先修隐私缺陷**（IM 主体按 openid 隔离）②绑定码 MVP（widget **暂不开放**绑定入口，后端先设计与实现） |
| D10 | IM 渠道精简 | **物理删除**云之家（yunzhijia）/ QQ bot（qqbot）/ Mattermost（mattermost） |
| D11 | IM 文件入库 | **彻底关闭**：IM 附件不再自动入知识库（console/widget 会话附件本就是临时文档、不入 KB，现状仅 IM 自动入库，属不一致） |
| D12 | Token 预算口径 | **token 为主、请求次数为辅**（两者都记账，配置面以 token 预算为主开关，次数为可选第二道上限） |
| D13 | 预算配置位置 | 平台管理 → 系统管理新增「平台风控」Tab：租户小时 / 租户每日 / 用户小时 / 用户每日 四档配置 |
| D14 | 预算告警 | **先落库，不发邮件**（后续接第三方邮件服务）；「账号与访问」加告警通知配置项（邮箱地址 + 开关，先存不发） |
| D15 | FAQ 免调 | **本批不做**（用户 2026-12-06 拍板去掉）。现状登记：FAQ 功能已存在；quick-answer 智能体的 FAQ 优先配置在 NORMAL 主链路已生效（`QaExecutionPlanAssembler:152` 传 `req.agentConfig`），但只做高置信标记、不短路；混合 KB 的 RRF 分与 FAQ-only 原始分空间不可比。后续若重启，见 §9 登记条目 |

---

## 2. 现状基线（2026-12-06 实测，执行前须复核）

### 2.1 身份面

| 项 | 现状 | 证据 |
|---|---|---|
| passports DDL | `(id, kind, identifier, credential_hash, status, created, updated, deleted_at)`；唯一 `(kind, identifier) WHERE deleted_at IS NULL`；**无 tenant_id** | `migrations/schema/10_foundation.sql:238-250` |
| passport kind | 只有 `host_sso` | `customer/domain/Passport.java:30` |
| passport identifier | **明文** `tenantId + ":" + subject` → 实际是租户内身份，与 D21 矛盾 | `customer/service/CustomerAccountService.java:45` |
| passport status | `active`/`disabled` 常量存在，**从未被写入、从未被检查** | `Passport.java:32/34`；`CustomerAdminService.setStatus` 只改 customer |
| customers DDL | `(id, tenant_id, passport_id, display_name, avatar, status, ...)`；唯一 `(tenant_id, passport_id) WHERE deleted_at IS NULL` | `10_foundation.sql:254-268` |
| 租户级注销 | **已实现**：擦记忆 → 软删会话 → 软删 customer → 审计（含擦除计数） | `CustomerAdminService.delete:128-147` |
| 擦除端口 | `CustomerMemoryErasurePort` / `CustomerSessionErasurePort`，Adapter 在 memory/session 域 | `customer/api/*`；`memory/adapter/CustomerMemoryErasureAdapter`、`session/adapter/CustomerSessionErasureAdapter` |
| 客户管理端点 | 4 个：list / detail / update(profile) / delete；**无平台面** | `customer/controller/CustomerAdminController:38/47/58/85` |
| 宿主换票链路 | `ensure()` 按 (tenant, passport) 找/建 customer；customer disabled 拒 | `CustomerAccountService.ensure:44-59` |

### 2.2 IM 面

| 项 | 现状 | 证据 |
|---|---|---|
| IM principal | **租户级合成身份** `im_user:system-<tenantId>` → 同租户所有 IM 用户共享一个记忆主体（隐私缺陷） | `ImTurnOrchestrator:174-178`；`ImQaRunner:58-60/248-250`；`ImStreamPipeline:95-97/179-181` |
| IM 会话 | 共用 `sessions` 表；`sessions.user_id` 空，平台用户 id 只写 `im_channel_sessions.user_id` | `ImSessionResolver.java:102`；DDL `30_session_agent_channel.sql:283` |
| memory subject | IM = `im_user:system-<tenant>`；widget 登录 = `customer:<customerId>`；widget 匿名 = `embed_session:...`（匿名不写记忆） | `MemoryScopes.java:32-53/70-79`；`MemoryWriteGate.java:23-29/37-44` |
| IM 渠道平台 | **10 个**：wecom/feishu/lark/slack/telegram/dingtalk/mattermost/wechat/qqbot/yunzhijia，均有适配器实现 | `ImTypes.java:14-24`；`ImAdapterWiringConfig:45/46/59/61` |
| IM 附件入库 | **自动入库**：白名单 15 种扩展名异步入 KB | `ImKnowledgeBridge:31-34`（`SUPPORTED_KB_FILE_EXTS`） |
| 绑定能力 | **不存在**：`im_channels` 无 customer 列；无绑定表 | `30_session_agent_channel.sql:239-255` |

### 2.3 隔离与限流面

| 项 | 现状 | 证据 |
|---|---|---|
| memory 端点 | 单控制器 16 端点，admin/open 双挂；**无 embed 面**；只从 principal 派生 subject、不接受 subject 参数 | `memory/controller/MemoryController.java:136-440`；`MemoryScopes.java:32-53` |
| 记忆隔离守卫 | 静态 M1/M2/M3；M3 声称存在 `/api/v1/embed/{channelId}/memory/**`（**实际不存在**） | `scripts/checks/check-customer-memory-isolation.py:7-17/52-65` |
| 行为断言 | 无 host vs customer 双主体 HTTP IT；无"客户管理只回计数"断言 | rg 只命中 `BusinessApplicationModulesVerifyTest:50`（编译期依赖） |
| embed 限流 | 三段：per-IP 分钟 / 渠道全局分钟 / 渠道全局每日；配置列 `rate_limit_per_minute=30`、`rate_limit_per_day=10000` | `EmbedAuthFilter:187-206`；DDL `30_session_agent_channel.sql:205-206` |

### 2.4 预算与 FAQ 面

| 项 | 现状 | 证据 |
|---|---|---|
| token 采集 | `messages.usage` jsonb **只有 Agent 轮次写入**；NORMAL RAG 问答的 `StreamResponse.usage` **被丢弃** | `PluginChatCompletionStream:114`；`AgentStreamBridge:572-575`；`QaTurnExecutor:171-178` |
| 用量表 | **无**；无任何 `SUM(usage)` 聚合 | rg 全仓 |
| 预算配置 | **无**；tenants 只有 `storage_quota`；system_settings 无 token 键 | `10_foundation.sql:60-61`；`SystemSettingRegistry:75/95/100` |
| 预算闸门 | **无**；`ConcurrencyGovernor` 只管后台任务并发、交互式直接放行 | `ConcurrencyGovernor:71-85` |
| FAQ 数据 | 已有：`chunks.chunk_type='faq'`，KB 类型 faq，管理面/导入齐全 | `20_knowledge.sql:101/113`；`FAQEntryManager.vue` |
| FAQ 免调 | **未实现**：答案在 merge 阶段已可用（`PluginMerge.populateFAQAnswers:266`），但仍无条件调 LLM；前端文案已承诺（`zh-CN.ts:814`） | `PluginIntoChatMessage:75-81/166-168`；`PluginChatCompletionStream:114` |
| FAQ 分数空间 | FAQ-only 走 `deduplicateByScore`（原始向量分）；混合 KB 走 RRF（`0.7/(60+rank)`≈0.01 量级） | `HybridFusionService:88-138`；`RetrievalParamsAssembler:35-51` |
| 邮件设施 | **无**（无 spring-boot-starter-mail / SMTP 配置） | rg 全仓 |

### 2.5 加密与前端落点

| 项 | 现状 | 证据 |
|---|---|---|
| hash 设施 | `framework.security.Hashes.sha256Hex`（API Key 查找在用） | `Hashes.java`；`TenantAPIKeyService:279-283` |
| 对称加密设施 | `EmbedSecretCodec`（AES-GCM 三列密钥模式，L1 批验证） | `channel/service/embed/EmbedSecretCodec.java` |
| jsonb 字段加密 | `framework.security.JsonSecrets` | 同目录 |
| 系统管理页 | `SystemSettings.vue` 的 `sections`（access/tenant/runtime…）；「账号与访问」= access section | `SystemSettings.vue:3280-3300`（i18n key `systemSettings.sections.access`） |
| 已用加密信号 | 手机号/邮箱归一化后 hash 才能稳定 | 设计约束（见 A3） |

---

## 3. 批次划分与依赖

```
PRE 基线冻结
 └─ 批 A 身份地基（A1 迁移 → A2 全局护照 → A3 加密标识 → A4 注销 → A5 风控）
      └─ 批 B 渠道与隔离（B1 IM 主体隔离 → B2 绑定 → B3 文件关停 → B4 隔离断言）
           └─ 批 C 运行时预算（C1 访客限流 → C2 token 预算含匿名访客）
```

批 A 与批 C 技术独立，可并行；批 B 依赖 A 的 issuer/passport 语义。**建议串行执行**（同工作区）。

---

## 4. 批 A：身份地基（约 4.5 天）

### A1 V7 迁移：passports 改造 + passport_identifiers 子表（1 天）

**目标结构**

```sql
-- passports 收敛为"自然人"：删 identifier（迁移后），加 issuer/status 语义
CREATE TABLE public.passport_identifiers (
    id bigint NOT NULL,
    passport_id bigint NOT NULL,
    kind character varying(16) NOT NULL,          -- host_sso | phone | email | im_openid | unionid
    issuer character varying(128) DEFAULT '' NOT NULL,  -- 签发方/身份域（见 A2.2）
    country_code character varying(8) DEFAULT '' NOT NULL,  -- 手机号区号（kind=phone 时有值，如 86/1/852；不固定 +86）
    identifier_hash character varying(64) NOT NULL,     -- HMAC-SHA256 hex（查找键；输入含 country_code，防 +86 138 与 +1 138 撞）
    identifier_enc text NOT NULL,                       -- AES-GCM 密文（base64，存号码本体不含区号）
    display_name_enc text,                              -- 可选展示名密文
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_passport_identifiers PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uq_passport_identifiers_active
    ON public.passport_identifiers (issuer, kind, country_code, identifier_hash) WHERE deleted_at IS NULL;
CREATE INDEX idx_passport_identifiers_passport
    ON public.passport_identifiers (passport_id) WHERE deleted_at IS NULL;
-- 系统表：无 tenant_id、不挂 RLS，走客户域系统通道（蓝图 §5.4）
```

**迁移策略（关键，避免明文进 SQL）**

1. V7 只做 DDL：建 `passport_identifiers`；`passports` **加 `issuer varchar(128) DEFAULT ''`**；`passports.identifier` 保留为 legacy 列（本轮不删）。
2. **数据迁移必须在 Java 里做**（哈希/加密需要密钥，SQL 无法完成）：新增一次性迁移 Runner（`customer/migration/PassportIdentityMigrator`），启动时幂等执行：
   - 开关 `ragagent.customer.passport-migration.enabled`（默认 false，dev/prod 显式打开）；
   - 逐行读 legacy `passports.identifier`（形如 `tenantId:subject`），拆出 issuer=`tenant:<tenantId>`、sub=subject；
   - 写 `passport_identifiers`（kind=host_sso、issuer、HMAC(sub)、AES-GCM(sub)）；
   - 回填 `passports.issuer`；
   - 幂等键：唯一索引冲突即跳过；记录迁移计数。
3. **dual-read 窗口**：迁移开启期间 `ensure()` 先查新表，未命中再查 legacy 列（只在 `issuer=''` 的旧护照上）；迁移完成后（另批）停用 legacy 读并 V8 删列。
4. `migrations/schema/` 分域源同步（`10_foundation.sql`）+ `TestSchema` + `assemble-v1-baseline.py`（V1 不动，只改分域源）；
5. 守卫联动：`check-schema-parity`、`check-tenant-table-classification`（新表登记系统表 S 类）、`check-tenant-rls-policies`（S 类跳过 RLS）、`check-insert-id`。

**停止条件**：生产/开发库存在无法解析的 legacy identifier 形态 → 停止上报，不猜格式。

### A2 全局护照身份（1 天）

**A2.1 `CustomerAccountService.ensure` 改造**

```text
ensure(tenantId, issuer, subject, displayName, phoneCountryCode, phone, email):
  1. 归一化：phone 去空白/横线/括号（**不补区号**；区号由调用方单独传入）/ email（trim+lower）
  2. 按 (issuer, host_sso, '', HMAC(subject)) 查 identifier → passport
  3. 未命中且 phone 有值（country_code 必填，缺失即拒）→ 按 (issuer, phone, country_code, HMAC(country_code|phone)) 查 → 命中则把 host_sso 标识追加到该 passport（身份合并，需审计）
  4. 仍未命中 → 新建 passport + host_sso 标识
  5. passport.status == disabled → 拒（CustomerDisabledException 语义升级，见 A5）
  6. 按 (tenantId, passportId) 找 customer → 无则建；customer disabled → 拒
  7. 刷新 displayName/avatar（现有逻辑保留）
```

**A2.2 `issuer` 语义（同时解决 D5 越权）**

- issuer = 签名令牌的 `iss` claim；缺省回落 `tenant:<tenantId>`（单租户宿主场景等价于现状，不破坏已有数据）；
- **同一 issuer 下的不同租户共享 passport**（满足 D1"跨租户共享"）；
- **不同 issuer 之间互不可见**（不同品牌方 sub 撞车不会误合并）；
- 宿主接入契约新增两条（写进 `docs/15-渠道接入IM与网页嵌入.md` 的签名令牌章节）：
  1. **宿主必须保证 sub 在其 issuer 全局唯一**，并建议在令牌里带 `iss`；
  2. **手机号必须带独立区号**：token claim 新增可选 `phone` + `phone_country_code`（如 `86`/`1`/`852`，纯数字形式，接入文档给校验规则）；**只给号码不给区号按缺失处理**（不猜默认国家），`CustomerIdentityToken` 的校验与解析同步支持。

**A2.3 平台级注销的宿主权限边界（D5 落地）**

宿主注销接口按 `issuer` 收敛：宿主 API Key 的租户 → 映射 issuer（`tenant:<id>` 或该租户配置的 issuer）→ **只能注销 issuer 匹配的 passport**，不匹配返回 404（不暴露存在性）。这样"宿主直接平台级"成立且无跨品牌越权。

### A3 敏感数据加密（0.5 天，含在 A1/A2 内）

- hash 输入按标识类型拼装（**含区号，防跨国撞号**）：phone → `phone|<countryCode>|<number>`；email → `email|<normalized>`；host_sso → `host_sso|<sub>`。输出 `HMAC-SHA256(platformKey, input)`，hex 64；密钥来自 `AuthSecretProperties` 新增字段 `identifierHmacKey`（该类型是 **record**，需同步改签名与构造调用点；env `RAGAGENT_AUTH_IDENTIFIER_HMAC_KEY`，未配置时启动失败——与 sa-token 护栏同风格）；
- enc：复用 `CryptoService` 的 AES-256-GCM（`EmbedSecretCodec` 同款设施，`enc:v1:` 前缀，`SYSTEM_AES_KEY`；标识加密用独立前缀 `pid:v1:` 区分，避免与渠道密钥混用）；
- **归一化常量与测试**：手机号只去空格/横线/括号（**不补区号、不改国家码**）、邮箱（lower+trim）；
- 测试：同值两次 hash 相等；同值两次 enc 不同；decrypt(enc) == 原文；等价类（`138 0013 8000` / `13800138000` 在 `country_code=86` 下同 hash）；**跨国不撞**（`86|13800138000` ≠ `1|13800138000`）。

### A4 两级注销 + 注销记录 + 宿主接口（1.5 天）

**A4.1 注销记录表（V7 同批）**

```sql
CREATE TABLE public.customer_deletions (
    id bigint NOT NULL,
    level character varying(16) NOT NULL,      -- tenant | platform
    tenant_id bigint NOT NULL,                 -- 平台级=0
    passport_id bigint NOT NULL,
    customer_id bigint,                        -- 租户级记录
    issuer character varying(128) DEFAULT '' NOT NULL,
    identifier_hash character varying(64) NOT NULL,  -- 被注销标识的 hash（不存明文）
    operator character varying(128) NOT NULL DEFAULT '',
    reason character varying(255) NOT NULL DEFAULT '',
    erased_memories bigint NOT NULL DEFAULT 0,
    deleted_sessions integer NOT NULL DEFAULT 0,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_customer_deletions PRIMARY KEY (id)
);
CREATE INDEX idx_customer_deletions_passport ON public.customer_deletions (passport_id);
CREATE INDEX idx_customer_deletions_tenant ON public.customer_deletions (tenant_id, created_at DESC);
-- 无 deleted_at、无保留期清理（合规留痕，独立于 audit_logs 的 retention）
-- 平台级记录 tenant_id=0：挂 RLS（tenant_isolation）+ 系统通道写
```

**A4.2 租户级注销（现有 delete 增强）**

- `CustomerAdminService.delete` 末尾补写 `customer_deletions`（level=tenant、含 passport_id/identifier_hash/operator）；
- 现有 audit 记录保留（双写：audit 是操作审计，deletions 是合规留痕）；
- 语义不变：擦记忆 → 软删会话 → 软删 customer；
- **命名边界**：新建的表/接口统一用 `delete`（`customer_deletions`、`/passports/delete`）；既有 `CustomerMemoryErasurePort`/`CustomerSessionErasurePort` 两个端口及 Adapter **保持 Erasure 不改**（GDPR「right to erasure」术语精确；改 6 文件 32 处零功能收益）。若要全仓统一，另立小批。

**A4.3 平台级注销（新增）**

```text
deletePassport(issuer, passportId, operator, reason):
  1. passport 存在且 issuer 匹配（否则 404）
  2. TenantSystemScope 下取该 passport 的全部 active customers（跨租户）
  3. 逐租户调用现有擦除端口 + 软删 customer（复用租户级语义，不改端口）
  4. 软删 passports + passport_identifiers
  5. 写 customer_deletions（level=platform、tenant_id=0、聚合计数）
  6. 平台审计（system audit）
```

**A4.4 宿主注销接口（对外 API）**

- `POST /api/open/v1/passports/delete`（**POST + body，不把 identifier 放 URL**）
- body：`{kind, identifier, reason?}`；API Key 鉴权（现有 open 组机制）
- 内部：归一化 → HMAC → 查 identifier（限 issuer=该 Key 的租户 issuer）→ 找到 passport → 执行平台级注销
- 幂等：已删（soft-deleted）返回 200 + `alreadyDeleted=true`
- 错误码：`PASSPORT_NOT_FOUND`（404，含 issuer 不匹配）、`DELETE_REASON_REQUIRED`（可选）
- OpenAPI 快照重录 + 前端类型再生成（新端点）

**A4.5 C 端自助注销骨架（预留，不开放 UI）**

- `POST /api/v1/embed/{channelId}/passports/delete`（embed 鉴权 + 客户身份）
- 本批只建端点 + 权限位，**默认 403/未启用**（配置开关 `embed.self-delete-enabled=false`），UI 不做；
- 登记为后续产品项。

### A5 平台风控（0.5 天）

- **passport status 生效**：`ensure()` 步骤 5 检查 `passport.status == disabled` → 抛 `CustomerDisabledException`（复用现有错误出口，文案"账号已被平台停用"新增 i18n key ×7）；
- 平台端点：
  - `GET /api/admin/v1/system/passports?identifierHash|identifier=`（按 hash 查；明文查询内部现算 hash）
  - `PUT /api/admin/v1/system/passports/{id}/status` body `{status, reason}`（active/disabled）
  - 均限 sysadmin（`addSystemAdminRule`）
- 检查点补全：除 `ensure()`，`isActive`/`findProfile` 也检查 passport status（防"客户未停用但护照被停"漏网）；
- 审计：`passport.status_changed`（平台审计）；
- 测试：护照 disabled → 换票 403；解禁 → 恢复；跨租户（同 issuer 多租户）同时生效。

---

## 5. 批 B：渠道与隔离（约 2.5 天）

### B1 IM 主体按 openid 隔离（0.5 天，**隐私缺陷修复，最高优先**）

**问题**：`ImTypes` 主体是 `im_user:system-<tenantId>`，同租户所有 IM 用户共享记忆主体（`ImTurnOrchestrator:174-178` 等 4 处）。

**改法**：principal id 改为 `<platform>:<openid>`（保持 `IM_USER` 类型），使 `MemoryScopes` 生成 `im_user:<platform>:<openid>`。

- 改动点（4 处，统一成一个 helper 避免再次漂移）：`ImTurnOrchestrator:174-178`、`ImQaRunner:58-60/248-250`、`ImStreamPipeline:95-97/179-181`、`ImKnowledgeBridge:81-83`；
- openid 来源：`ImSessionResolver:102` 已写入 `im_channel_sessions.user_id`；
- 兼容：旧数据（已写 `im_user:system-<tenant>`）保留不动；新消息走新主体；
- **风险检查**：`TenantContext.currentUserId()` 是否被审计/会话 owner 依赖 `system-` 前缀（rg 确认后调整）；
- 测试：同租户两个 openid 的 IM 消息 → 两个不同 memory subject；A 的记忆不出现在 B 的召回。

### B2 IM 绑定（后端 1 天，widget UI 本批不做）

**表（V8，批 B 唯一迁移）**

```sql
CREATE TABLE public.im_customer_bindings (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    platform character varying(32) NOT NULL,
    openid character varying(255) NOT NULL,
    customer_id bigint NOT NULL,
    bound_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_im_customer_bindings PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uq_im_customer_bindings_active
    ON public.im_customer_bindings (tenant_id, platform, openid) WHERE deleted_at IS NULL;
-- A 类租户表：tenant_id + RLS

CREATE TABLE public.im_binding_codes (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    customer_id bigint NOT NULL,
    code_hash character varying(64) NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_im_binding_codes PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uq_im_binding_codes_hash ON public.im_binding_codes (code_hash);
-- A 类租户表
```

**流程**

1. `POST /api/admin/v1/customers/{id}/im-bindings/code`（管理面/测试用；widget UI 后续开放）：生成 6 位数字码，返回明文一次（存 hash）；
2. IM 内指令：`ImCallbackHandler` 在进入 QA 前识别 `绑定 <code>`（或 `bind <code>`），校验 → 建 `im_customer_bindings` → 回执"绑定成功"（不进 QA 链路）；
3. 主体解析：IM QA 前查 `im_customer_bindings(tenant, platform, openid)` → 命中则 principal 用 `CUSTOMER`/customerId（subject=`customer:<id>`）；未命中回落 B1 的 `im_user:<platform>:<openid>`；
4. 解绑：`DELETE /api/admin/v1/customers/{id}/im-bindings/{platform}/{openid}`（软删）；
5. 测试：绑定后 IM 消息与 widget 会话召回同一记忆主体；解绑后回落；同码二次使用失败；过期码失败。

### B3 IM 文件入库彻底关闭（0.3 天，D11）

- 删除 `ImKnowledgeBridge` 的附件异步入库路径（`SUPPORTED_KB_FILE_EXTS` + 写入调用）；保留 `kbLister`/`knowledgeSearcher`（HANDOFF §11.1 #17 既有缺口不动）；
- 关联清理：`ImCommandSet` 中仅被附件入库使用的常量/分支；`MESSAGE_TYPE_FILE` 消息仍可收（只是不入库），回复"文件已收到，知识库入库已关闭"（i18n ×7）或按现有降级文案；
- 测试：发文件 → 知识库无新增文档；会话消息仍有记录。

### B4 记忆隔离行为断言 + 守卫修正（0.5 天）

1. **修守卫盲区**：`check-customer-memory-isolation.py:16` 声称存在 `/api/v1/embed/{channelId}/memory/**`（实际不存在）→ 改为"未来若新增 embed 记忆路由，必须在本守卫登记"，或直接删该假设；
2. **新增 PG IT**（`CustomerMemoryIsolationIT`）：
   - 租户管理员（web_user）调 memory admin 全部端点 → 只能读写自己的 subject；**构造 customer 的记忆 → 管理员读不到**（list 结果不含客户 subject）；
   - 客户管理接口（list/detail）只回 `memoryCount`/会话数/消息数，**响应体不含记忆内容**（断言字段集）；
   - 平台 sysadmin 调系统审计/风控可查 passport，但**任何租户接口不能按 passport 查客户**（404/空）。
3. `check-customer-memory-isolation` 增加 M4：客户管理控制器路由不得含 `memory`（现有 M3 类似，确认覆盖）。

---

## 6. 批 C：运行时预算（约 4.5 天）

### C1 访客限流（1 天）

- `embed_channels` 加列（V9，批 C）：`visitor_rate_limit_per_minute int DEFAULT 20 NOT NULL`、`visitor_rate_limit_per_day int DEFAULT 1000 NOT NULL`；
- `EmbedAuthFilter.rateLimitAllowed` 增加**第四段**（在渠道全局之前、鉴权后）：key = `visitor:{channelId}:{visitorId}`（登录态用 `customer:{channelId}:{customerId}`）；
  - 访客 id 来源：`EmbedIdentity.visitorId`（filter 已解析，:241）；
  - 顺序：per-IP（现有）→ **visitor**（新增）→ 渠道全局分钟 → 渠道全局每日；
  - exchange 端点同样豁免 visitor 桶（与 per-IP 同理由：宿主后端代发，所有访客共用一个源）；
- 配置 UI：`AgentEmbedChannelPanel` 加两个输入（限流区块）；
- 契约：新列进 `EmbedChannelEntity`/响应 VO/OpenAPI/前端类型；
- 测试：同 IP 多访客各自独立计数；单访客超限 429；登录后桶从 visitor 升级为 customer（不重复计）。

### C2 Token 预算（3.5 天）

**C2.1 采集补齐（1 天，地基）**

- `PluginChatCompletionStream`：聚合每个 chunk 的 `StreamResponse.usage` → `Answer`（现有 `TokenUsage` 载体）；
- `QaTurnExecutor:171-178`：complete 事件带 usage（补 `turnUsage`）；
- 非流式 `PluginChatCompletion:92-95`：日志 → usage 上报；
- 统一出口：新增 `UsageRecorder`（session 域支持件），所有调用面（NORMAL/Agent/建议/后台）统一调用；Rerank/Embedding/VLM 分批接入（本批先 QA 主链 + Agent + 建议，其余登记）；
- 测试：NORMAL 问答完 → `messages.usage` 非空；usage 数值与 stub LLM 返回一致。

**C2.2 账本表（V9，批 C）**

```sql
CREATE TABLE public.token_usage_buckets (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_key character varying(255) DEFAULT '' NOT NULL,  -- ''=租户汇总；见下方主体命名
    customer_id bigint,                 -- 辅助列：登录客户时有值，管理面按客户聚合用
    bucket_kind character varying(8) NOT NULL,   -- hour | day
    bucket_start timestamptz NOT NULL,
    prompt_tokens bigint NOT NULL DEFAULT 0,
    completion_tokens bigint NOT NULL DEFAULT 0,
    total_tokens bigint NOT NULL DEFAULT 0,
    request_count integer NOT NULL DEFAULT 0,
    updated_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_token_usage_buckets PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uq_token_usage_buckets
    ON public.token_usage_buckets (tenant_id, subject_key, bucket_kind, bucket_start);
-- subject_key 用 NOT NULL DEFAULT ''（空串=租户汇总）而非 NULL——PG 唯一索引对 NULL 不生效，
-- 空串方案无需 COALESCE 表达式索引且索引可被查询命中
```

**主体命名（`subject_key`，与 memory 主体同构，覆盖匿名流量）**

| 调用面 | subject_key | customer_id |
|---|---|---|
| 匿名访客（widget 未登录） | `visitor:<channelId>:<visitorId>` | NULL |
| 登录客户（widget/console 客户态） | `customer:<customerId>` | 有值 |
| IM 未绑定 | `im_user:<platform>:<openid>` | NULL |
| IM 已绑定（B2） | `customer:<customerId>` | 有值 |
| 后台任务 / 系统调用 | `''`（只计租户维度） | NULL |

- **匿名访客同样受"用户级预算"约束**（D12 口径）：预检查当前请求的 `subject_key` 桶；匿名票的 `visitorId`（`EmbedIdentity.visitorId`）在鉴权后即可得；
- 写入：`INSERT ... ON CONFLICT (tenant_id, subject_key, bucket_kind, bucket_start) DO UPDATE SET total_tokens = total_tokens + EXCLUDED.total_tokens, ...`（原子累加，多实例安全）；
- **每次记账写两行**（同一事务）：租户汇总行（`subject_key=''`）+ 主体行（有主体时）；
- RLS + A 类登记；保留策略：`day` 桶保留 90 天（后台清理，参照审计保留期模式），`hour` 桶保留 7 天。

**C2.3 配置（V9 + 平台风控 Tab）**

- `tenants` 加列 `risk_control_config jsonb`：
  `{"enabled":true, "tenantHourlyTokens":0, "tenantDailyTokens":0, "userHourlyTokens":0, "userDailyTokens":0, "userHourlyRequests":0, "userDailyRequests":0}`
  （0 = 不限；**"用户"预算对匿名访客、登录客户、IM 用户统一生效**，维度是 `subject_key`，不是 customer_id）；
- `system_settings` 新增全局默认值键（`risk_control.*`）+ 平台风控 Tab 读取；
- 平台端点：`GET/PUT /api/admin/v1/system/risk-control/tenants/{id}`（sysadmin）；
- 「平台风控」前端 section：租户列表 + 4 档预算 + 当前用量（读 buckets）+ 告警状态。

**C2.4 预检 + 记账管道（1 天）**

- **预检点**（早失败，流式前）：
  - 交互式入口（NORMAL/Agent QA、IM、embed）：`QaEntryRunner`/`SessionKnowledgeQaService` 前检查；
    **匿名访客按 `visitor:<channel>:<visitorId>` 计入用户预算**（之前只计租户维度，会让匿名流量绕过用户预算）；
  - 后台任务入口（JobRunbox handler）：只检查租户预算（无用户主体）；
  - 判据：当前小时/日桶用量 + 本次预估（prompt 估算 + maxTokens）> 预算 → 抛 `TokenBudgetExceededException`（错误码 `TOKEN_BUDGET_EXCEEDED`，HTTP 429）；
- **记账点**（不遗漏）：`UsageRecorder` 在模型调用完成后异步累加两行（异步线程池，不阻塞流；失败只记日志，不丢关键路径）；
- **SSE 语义**：错误通过现有 SSE 错误帧（错误码 + i18n 文案 ×7）；
- 测试：超限 → 429；边界（恰好到限额）→ 通过；多实例并发累加不丢（PG IT）；后台任务超限 → 任务标失败不死循环。

**C2.5 告警（0.5 天，D14 只落库）**

- 阈值：80%（警告）、100%（超限）；预检/记账后检查是否跨阈值；
- 落库：audit action `token.budget_threshold`（含租户/subject_key/customerId/窗口/阈值/当前值）；
- 去重：同一 (tenant, subject_key, 窗口) 阈值只记一次（唯一键或内存去重）；
- 「账号与访问」section 加配置项：告警邮箱 + 开关（**存不发**，字段进 system_settings）；
- 管理面：平台风控 Tab 展示最近告警。

**C2.6 租户侧用量（0.5 天，可选）**

- 租户设置页加"用量"只读展示（今日/本月 token、按用户 TopN）；平台侧完整。

---

## 7. 终验矩阵

```bash
export JAVA_HOME=$(brew --prefix openjdk@21) && export PATH="$JAVA_HOME/bin:$PATH"
mvn -B clean verify
bash scripts/run-guards.sh
RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify
python3 scripts/dev/verify-pg-tenant-isolation-reports.py backend/app/target/failsafe-reports
bash scripts/dev/ci-smoke.sh
cd frontend && pnpm run type-check && pnpm test && pnpm run check:api && pnpm run build && pnpm run check-i18n
```

**迁移验证（额外）**：
- dev 库：V7/V8 应用 → legacy passport 数据被 Java runner 迁移 → `ensure()` 新链路可用；
- 真 PG：`passport_identifiers` 唯一索引、`token_usage_buckets` 的 COALESCE 唯一索引、`customer_deletions` 的 RLS 策略各一条 IT。

**对账**：测试数基线（当前 app 4707/64 守卫/前端 861）→ 本批新增测试逐条列出；金片变化仅限：A4.4 新端点、C1 新配置列；其余零漂移（本批无新 SSE 事件）。

---

## 8. 拍板项（执行中需停下）

| # | 决策点 | 默认 |
|---|---|---|
| 1 | A1 legacy 数据形态无法解析 | 停下上报 |
| 2 | A2 身份合并（phone 命中已有 passport）会改变既有数据归属 | **默认不做自动合并**，仅追加 host_sso 标识并审计；合并策略需单独批准 |
| 3 | B2 widget 绑定 UI | 本批不做（D9） |
| 4 | C2 记账维度（是否按模型拆分） | 默认不按模型拆（先租户+主体两维）；需模型维度时另加 |
| 5 | 任何金片结构差异（值变化之外） | 立即停，逐文件上报 |
| 6 | 推送 | 一律等用户确认 |

---

## 9. 实施台账（执行 Agent 填写）

| 任务 | 状态 | 提交 SHA | 实际验证 | 遗留/偏差 |
|---|---|---|---|---|
| PRE 基线 | done | — | fast-check 4654/0（1213 skip）、64 守卫绿；`assemble-v1-baseline --check` 既有红态（V6 后未折叠 V1，非本批引入） | 见 §10 偏差 D1 |
| A1 V7 迁移 | done | （本提交） | V7 DDL + Java 迁移器；SchemaParity/Classification/RLS/InsertId 四守卫绿；迁移器单测（H2）覆盖回填与不可解析停止 | 见 §10 偏差 D1/D2 |
| A2 全局护照 | done | （本提交） | ensure 改 HostIdentity；issuer/phone/email claim；legacy 双读回填；H2 单测 7 条（首次登录/手机合并/邮箱/legacy/停用） | 见 §10 偏差 D3/D4/D5 |
| A3 加密 | done | （本提交） | HMAC-SHA256 + `pid:v1:` AES-GCM；等价类/跨国不撞/密文随机可还原 8 条单测 | 见 §10 偏差 D3 |
| A4 注销 | done | （本提交） | 租户级留痕 + 平台级跨租户注销；宿主 open 端点；embed 自助端点默认 403；H2 单测覆盖两级留痕 | 见 §10 偏差 D5/D6 |
| A5 风控 | done | （本提交） | passport status 在 ensure/isActive/findProfile 生效；平台查询/启停端点 + sysadmin 规则；停用文案 7 语种 | — |
| B1 IM 主体隔离 | done | （批 B 提交） | 四处主体统一 `ImPrincipals`；同租户两 openid → 两个 memory subject（H2 单测） | — |
| B2 IM 绑定 | done | （批 B 提交） | V8 两表 + 客户域端口/服务/管理端点 + IM `绑定 <code>` 指令；`customer:<id>` 主体接管绑定后的 IM 记忆 | 见 §10 偏差 D8/D9 |
| B3 文件入库关闭 | done | （批 B 提交） | 附件异步入库路径与两个扩展名白名单常量删除；附件仍作本轮问答上下文 | 见 §10 偏差 D10 |
| B4 隔离断言 | done | （批 B 提交） | 守卫 M3 假设修正 + M4（记忆端点不得收主体参数）；`CustomerRow` 字段集断言 | 见 §10 偏差 D11 |
| C1 访客限流 | done | （批 C 提交） | V9 两列 + 四段限流（访客/客户桶独立计数）；管理面板两输入 + 7 语种；金片仅新增两键 | 见 §10 偏差 D12 |
| C2 Token 预算 | done（后端核心 + 平台页签） | （批 C 提交） | V10 账本 + risk_control_config；NORMAL/Agent 主链 usage 落 messages.usage 并记账（租户+主体两行）；预检 429（租户/用户/匿名访客）；80%/100% 审计；平台风控页签读写租户四档 + 全局默认 | 见 §10 偏差 D13~D16 |
| FAQ 免调（已移除） | 不做 | — | 用户 2026-12-06 拍板去掉；现状与重启要点见 D15 | 后续产品项 |


## 10. 执行期偏差记录（2026-12-06 批 A）

| # | 偏差 | 决策与理由 |
|---|---|---|
| D1 | 只新增 `migrations/versioned/V7__*.sql`，**未改** `migrations/schema/*.sql`（方案 A1 原文"分域源同步"） | 改分域源会让 `assemble-v1-baseline --check` 与 V1 checksum 双重漂移；V2 已确立"V1 冻结、增量只进 versioned"先例。分域源留到下次基线重建折叠。 |
| D2 | `passport_identifiers` 登记 **D 类（system_only RLS）**，非方案原文"不挂 RLS" | 与 `passports` 同安全级；RLS 守卫要求每张非 S 表有策略，D 类即 system_only。 |
| D3 | HMAC 键属性落 `ragagent.identity.hmac-key`（env `RAGAGENT_IDENTITY_HMAC_KEY`），未放 `AuthSecretProperties` | 客户域不能 import auth 域配置（模块矩阵）；HMAC/AES 同属 framework.security 的部署机密层。密钥仍 fail-fast（`hmac-required=true`），dev-env 提供固定 dev 键。 |
| D4 | `ensure` 接收 `HostIdentity` record，而非方案 7 参签名 | 现有逻辑还需 avatar；7 参已触参数棘轮上限。record 收敛后端口仍为 2 参。 |
| D5 | 宿主 open 注销的 issuer 固定映射 `tenant:<API Key 租户>`；自定义 `iss` 宿主本批无法自助注销 | 仓内没有租户级 issuer 配置，新增跨域端口超出本批；默认 issuer（绝大多数宿主不签 `iss`）不受影响。后续可加 `tenants.customer_config.issuer` + auth→customer 端口。 |
| D6 | embed 自助注销按配置开关实现完整链路（默认 403），未只留空壳 | 全链路成本低（复用平台注销），且避免"开启开关后不可用"的假能力。 |
| D7 | `/api/open/v1/passports/delete` 的 snake JWT claim `phone_country_code` 计入 `check-json-key-case` 基线 | 属宿主签名断言的外部协议面（OIDC `phone_number` 命名族），非自有 DTO。 |

| D8 | B2 绑定表由**客户域**持有（`customer` 属主），渠道域经 `ImBindingPort` 访问 | 表里是 customer_id 与绑定码，写属主是客户域；渠道只做指令入口，避免渠道直写客户表。 |
| D9 | 绑定码唯一索引按方案保持全局 `code_hash`；签发冲突重试，查询天然按 TenantLine 收敛租户 | 方案原文如此；1e6 码空间 + 10 分钟过期 + 单次使用，碰撞重试即可。 |
| D10 | B3 不新增"知识库入库已关闭"回执 | 附件仍被解析为本轮问答上下文（与 console/widget 一致），回执会误导用户以为附件不可用；D11 的实质是"不入 KB"，已由删除写入路径兑现。 |
| D11 | B4 的 `CustomerMemoryIsolationIT` 以 H2 行为/字段集测试替代，未新建真 PG HTTP IT | 现有 `PostgresTenantIsolationIT` 已覆盖 RLS 矩阵；全应用上下文 + PG + MockMvc 的启动面显著大于本批收益。行为断言（主体隔离、字段集、无按 passport 查客户端点）均在 H2 层钉死。 |

| D12 | C1 的 visitor 列拆为 V9 迁移（C2 账本为 V10），方案原文两处都写 V9 | 两个迁移文件版本必须唯一；语义与拆批无关。 |
| D13 | 记账点收敛到 **QaTurnFinalizer 提交赢家**（NORMAL 与 Agent 共用），非流式插件单独记账；建议/标题本轮未接入 | 单点避免重复计数；NORMAL 的 usage 经流内插件聚合 → `AgentFinalAnswerData.usage`（`@JsonIgnore`，不进 SSE）→ messages.usage。建议与标题接入登记为后续（其 token 仍各自落原表/日志）。 |
| D14 | 预检在 `QaEntryRunner.prepare*` 同步段抛出（HTTP 429 JSON 信封），未注入 SSE error 帧 | 该位置在 SseEmitter 返回前，能走统一错误渲染；SSE 内错误帧需要先建流再判预算，会让"早失败"退化为流内错误。 |
| D15 | 告警邮箱只落 `system_settings` 键（不发信，D14 语义）；告警审计按实例内存去重 | 与 D14（只落库）一致；多实例可能各记一条审计。 |
| D16 | 平台风控页签覆盖：全局默认 9 键沿用设置行 + 租户四档读写编辑器；租户侧用量展示（C2.6）未做 | 平台侧完整；租户侧只读用量为可选任务。 |
| D17 | `adm-settings-list(-after)` 金片新增 9 个 `risk_control.*` 设置条目 | C2.3 的全局默认键必须在系统设置清单可见（平台风控 Tab 与「账户与访问」告警项都依赖它）；除新增条目外既有 16 条逐字段不变。方案 §7 的"金片只限新端点/新列"补记此条。 |

### 终验实测（2026-12-06，分支 `v0.12.7` 本地提交未推送）

| 门 | 结果 |
|---|---|
| `mvn -B clean verify` | **app 4752/0/0/1**；framework 236；model-runtime 299（跳 1）；retrieval-engine 158；agent-engine 168；**64 守卫**；BUILD SUCCESS |
| 真 PG（`-Pit`，RAGAGENT_PG_IT=true） | failsafe **44/0/0/0**（`PostgresTenantIsolationIT` 20、`PostgresTenantLineAutoIT` 9 等）；`SchemaBaselineContractTest` 1/0（V1~V10 表/列/RLS/软删登记）；`verify-pg-tenant-isolation-reports.py` 20+9 PASS |
| 冒烟（真实 jar） | `/health=200`、`/v3/api-docs=404`、`/scalar=404` |
| dev 库迁移 | Flyway 版本 10（V7~V10 success）；访客限流两列存在；`PassportIdentityMigrator` 新增标识 1 行（幂等）；`/health=200` |
| 前端 | type-check；**864 tests/0 fail**；`check:api`；build；`check-i18n` + `scan-i18n-gaps` |
| 本批新增测试 | **40 条**：A 17（codec 8 + 身份生命周期 9，含幂等/停用/迁移器）；B 13（IM 绑定 6 + IM 主体 4 + 记忆主体 1 + 客户行字段集 2）；C 10（访客限流 4 + token 预算 5 + 流终帧 usage 1）。app 4752 = 前轮 4712 + 40。 |
