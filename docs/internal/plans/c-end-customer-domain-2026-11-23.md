# C 端客户域方案（passport + customer 独立体系）

- **日期**：2026-11-23　**状态**：方案（待评审，未开工）
- **上游拍板**：蓝图 D21「C 端账号独立体系」；`sa-token-migration-2026-11-22.md` 的「C 端账号体系拍板」节（passport+customer 两表、widget 代客登录、IM 绑定、宿主不可读客户私人记忆）
- **性质**：本文件只做设计，不含实施代码；实施按 §9 分批立项

---

## 1. 现状锚点（实测，2026-11-23）

| 面 | 现状 | 对 C 端的影响 |
|---|---|---|
| 员工账号 | `users`（id uuid / username / email / password_hash / tenant_id / is_system_admin / can_access_all_tenants / preferences） | **不改**：保持员工语义纯净 |
| 租户关系 | `tenant_members(user_id, tenant_id, role, status)` | C 端不进这张表（customer 不是「租户成员」） |
| 记忆主体 | `memory_subjects.subject_id` 形如 `web_user:<uuid>`、`im_user:wecom:<ch>:<u>`；`memory_items.subject_id` 同构 | **关键扩展点**：新增 `customer:<customerId>` 前缀即可复用全部记忆能力 |
| 会话 | `sessions.tenant_id` + `sessions.embed_visitor_id`（浏览器本地随机串，**非登录身份**，仅 embed 会话有值，V2 迁移） | 代客登录后由「随机访客 id」升级为稳定 `customerId` |
| MCP 主体 | `McpPrincipal.EMBED_VISITOR` + `embedVisitorPrincipal(tenantId, channelId, visitorId)` | 需要新增 customer 主体类型，避免把客户伪装成访客 |
| 后台登录 | JWT（web_user），`/auth/refresh` 被前端 401 重放依赖 | C 端**不复用**这条会话链；走 Embed 通道 |

结论：**记忆与会话的隔离维度已经存在**（subject_id / tenant_id），C 端域不需要重建存储层，只需要一套正确的身份与授权语义。

## 2. 目标与边界

**目标**
1. 客户有稳定身份：一次注册，跨会话/跨设备/跨 IM 记忆连续。
2. 宿主（企业租户）能管客户账号，但**读不到**客户私人记忆。
3. IM 与 widget 的同一客户共享一份记忆。

**边界**
- 不动 `users` 表、不动现有后台登录与 RBAC 语义（拍板已否决「users 加 kind」的合一方案）。
- 不改现有 C 端 HTTP 契约：仍走 `/api/v1/embed/**`，Embed token 仍是访客唯一凭据。
- 新表新 DDL 属第二阶段，本方案给出字段但不含迁移脚本。

## 3. 数据模型（两表 + 一张绑定表）

### 3.0 渠道新增配置（`embed_channels`，不改表结构）

C 端的「登录模式」是**渠道级配置**，不是另一段嵌入代码：

| 字段 | 取值 | 说明 |
|---|---|---|
`authMode` | `anonymous` / `upgradeable`（默认） / `required` | 仅匿名；匿名可升级为客户；必须登录才能聊 |
`ssoSecret` | jsonb（两把，支持轮换） | 宿主后端签发客户身份用的密钥；`required/upgradeable` 必填 |

> 放在现有渠道配置（`publishToken` / `allowedOrigins` / `webhookSecret` 同一层），随渠道一起保存与轮换。

**UI 落点（实测现有结构）**：渠道编辑抽屉 = 左侧表单（`name` @L115、`allowedOrigins` @L131）+ 右侧部署区（`secure` tab 内含 node/go 两段示例 @L323-380）+ 「渠道密钥」卡片（@L386，可复制/轮换）。

| 配置 | 放在哪 | 理由 |
|---|---|---|
`authMode` | 表单区 **`allowedOrigins` 之后**，三态单选（仅匿名 / 匿名可升级 / 必须登录） | 与「谁能用」同属渠道级安全配置，放在一起用户一次配完 |
`ssoSecret` | 「渠道密钥」卡片**下方新增一行**「SSO 签名密钥」（可复制、可轮换，与 channel key 并列） | 都是给宿主后端用的凭据，视觉与操作保持一致 |
`hasSsoSecret` | 只读状态位（用于「未生成时提示先生成」） | 密钥值只在创建/轮换时回显一次，列表与详情只给状态 |

后端配套：`/api/v1/embed-channels/{id}` 的读写字段增加 `authMode`，另加 `POST /api/v1/embed-channels/{id}/rotate-sso-secret`（复用现有 `rotate-token` 的鉴权与审计口径）。

### 3.1 `passport`（全局身份，不带 tenant_id）

| 列 | 类型 | 说明 |
|---|---|---|
`id` | varchar(36) PK | 全局唯一身份 id |
`kind` | varchar(16) | `phone` / `email` / `im` / `anonymous`（匿名可后续绑定升级） |
`identifier` | varchar(255) | 规范化后的登录标识（手机号 E.164 / 小写邮箱 / `平台:渠道:用户id`） |
`credential_hash` | varchar(255) NULL | 密码或验证码凭据（IM/无密码登录为 NULL） |
`status` | varchar(16) | `active` / `disabled` |
`created_at` / `updated_at` / `deleted_at` | timestamptz | 标准三列 |
- **唯一约束**：`(kind, identifier) WHERE deleted_at IS NULL`。
- **不带 tenant_id**：一个自然人可以在多个租户下都有 customer 记录（见下），身份是全局的。
- 走系统通道读写（与 `users` 的系统管理员操作同款），**不挂 RLS**。

### 3.2 `customer`（租户内客户，按 tenant_id 隔离）

| 列 | 类型 | 说明 |
|---|---|---|
`id` | varchar(36) PK | customerId（会话、记忆主体都用它） |
`tenant_id` | integer NOT NULL | 归属租户（RLS 维度） |
`passport_id` | varchar(36) NOT NULL | 指向 passport |
`display_name` | varchar(255) NULL | 宿主可改；客人可改 |
`avatar` | varchar(500) NULL | |
`status` | varchar(16) | `active` / `disabled`（宿主可禁用） |
`quota` | jsonb | 宿主配的用量配额（会话数/消息数/存储），空表示不限 |
`created_at` / `updated_at` / `deleted_at` | timestamptz | |
- **唯一约束**：`(tenant_id, passport_id) WHERE deleted_at IS NULL`（同一人在同一租户只有一个 customer）。
- **隔离口径**：与现有 55 张表一致，靠 `tenant_id` 列 + 查询显式限定；行级安全（RLS）随挂起的「RLS 全量批」统一上，本域不单独提前引入。

### 3.3 `customer_im_binding`（IM 绑定）

| 列 | 类型 | 说明 |
|---|---|---|
`id` | bigint PK | |
`tenant_id` | integer NOT NULL | |
`customer_id` | varchar(36) NOT NULL | |
`platform` | varchar(32) | `wecom` / `feishu` / `dingtalk` / …（与 `im` 域已有的平台枚举一致） |
`channel_id` | varchar(64) | IM 渠道 id（同一平台多渠道路由） |
`platform_user_id` | varchar(128) | IM 侧用户 id |
`status` / `created_at` / `updated_at` | | 解绑用软删 |
- 唯一约束：`(tenant_id, platform, channel_id, platform_user_id) WHERE deleted_at IS NULL`。
- 一客户可绑多渠道；一渠道用户只能绑一个 customer。

## 4. 身份与会话

### 4.1 widget 代客登录（不自建密码体系）

沿用现有 Embed 通道，只把「访客」升级为「客户」：

```
宿主页面 → widget（Embed token）→ 客户在挂件内登录（手机号验证码 / 宿主 SSO 回填）
        → 后端校验 passport → 找到/创建 customer（按 tenant + passport）
        → 签发 Embed token（负载新增 customerId）→ 后续请求主体 = customer
```

- **会话主体**：新增 `customer:<customerId>`（对应拍板第 2 条），与 `web_user` / `embed_visitor` 并列；`TenantContext.Principal` 增加一种 kind，不新增 ThreadLocal。落地只动两处：`MemoryScopes.storageId(principal)` 与前缀常量。
- **Embed token**：负载从 `{channelId, tenantId, visitorId}` 扩为 `{channelId, tenantId, visitorId?, customerId?}`；`visitorId` 与 `customerId` 互斥（登录前访客、登录后客户）。
- **未登录**：行为与今天完全一致（`embed_visitor` + `embed_visitor_id`），保证老挂件零影响。
- **登录态失效**：token 过期 → 前端既有「换票重放」链路；换票失败按未登录处理，不强制跳转（访客场景无登录页）。

### 4.2 宿主 SSO 回填（一期唯一登录方式）

**职责划分**：宿主有账号体系，登录由宿主完成；我们只接受「宿主已认证的用户身份」，不存宿主密码、不发短信。

**两种接入形态（推荐第二种）**

| 形态 | 宿主怎么做 | 适用 |
|---|---|---|
| A. 页面属性签名 | 宿主后端给当前用户算出签名，渲染进宿主页面的挂件参数 | 静态页/无独立后端 |
| B. 后端换票（推荐） | 宿主页面调用 `RagAgent.identify(token)`，token 由宿主后端用我们发的渠道密钥签发（HMAC-SHA256 JWT，TTL ≤ 5 分钟） | 有后端，最安全 |

**载荷（两种形态内容一致）**

```json
{
  "sub": "<宿主自己的用户 id>",          // 必填，宿主域内稳定
  "name": "<显示名，可选>",
  "avatar": "<头像 URL，可选>",
  "iat": 1795500000,                     // 签发时间
  "nonce": "<随机串，防重放>"
}
```
签名输入：`channelId + "." + payload` ；密钥：**每渠道一把**（在下文管理面可看、可轮换，允许同时两把生效以便无缝换钥）。

**我们怎么校验**（`/api/v1/embed/customer/identify`）
1. 用 Embed publish token 确定渠道 → 取该渠道的 SSO 密钥；
2. 验签 + 校验 TTL（≤5 分钟）+ 查 nonce 缓存（防重放）；
3. 身份归一：`passport.kind = host_sso`，`identifier = "{tenantId}:{sub}"`（**同一宿主用户在同租户的多个渠道之间是同一个客户**）；
4. `customer` 按 `(tenant_id, passport_id)` upsert，返回新的 Embed 会话 token（负载含 `customerId`）；
5. 校验失败**不报错**，降级为匿名访客（`embed_visitor`）并记一条审计——嵌入到第三方页面时不能因为宿主的接入缺陷把聊天整体打挂。

**边界**
- 重放窗口靠 `iat` 时间窗限制（±5 分钟）+ 常量时间签名比对；**不做 nonce 去重**（需要共享存储，随 Redis 会话批一起上）。窗口内的重放风险由短 TTL 承担。
- 不提供「我们这边登录、宿主免登」的反向 SSO；
- 一期不支持一个页面切换多个宿主用户（切换 = 重新 `identify`，旧会话按匿名/新客户处理）；
- 宿主用户 id 泄露不构成越权：没有渠道密钥签不出有效 token；密钥泄露可单独轮换该渠道。

**与现有「secure 换票」模式的关系（重要：不新增代码形态）**

渠道面板已有的三种代码形态是 `iframe` / `widget` / `secure`，其中 `secure` 就是「宿主后端换票」（`POST /api/v1/embed/{channelId}/exchange`，前端不出现 publish token）。C 端登录**直接扩展这条链路**，不另起一套：

| 场景 | 调法 |
|---|---|
`authMode = required` | 宿主后端调 `exchange` 时多传 `customerToken`（宿主签名的客户身份）→ 返回的会话 token 直接带 `customerId` |
`authMode = upgradeable` | 先用匿名会话开聊；访客登录后调 `POST /api/v1/embed/{channelId}/identify` 升级，返回新 token（保留当前会话与消息，记忆主体从 `embed_visitor` 切到 `customer`） |
`authMode = anonymous` | 完全维持现状，`identify` 返回 403 |

因此**嵌入代码不需要新增「登录模式」tab**（3 形态 × 3 认证模式会变成 9 段代码，且同一渠道多段代码会语义冲突）。做法是：渠道设置里选认证模式 → 代码区在 `secure` tab 自动追加 `customerToken` 示例（node/go 各一段），`required` 模式下把 `iframe`/`widget` 两个 tab 置灰并提示改用 secure。

**示例代码放哪（现有位置，只扩展不新开）**：代码区的三个生成器都在 `packages/shared-chat/src/api/embed/index.ts`——`buildSecureServerNodeExample` / `buildSecureServerGoExample` / `buildSecureWidgetSnippet`（`secure` tab 的 node/go 二级 tab 已在用）。改造口径：

| authMode | `secure` tab（node/go 示例） | `iframe` / `widget` tab |
|---|---|---|
`anonymous` | 不变 | 不变 |
`upgradeable` | 原文保留 + 追加一段「访客登录后调 `identify` 升级」 | 不变 |
`required` | `exchange` 示例加 `customerToken` 参数，并在首行注释写明「须由宿主后端签名」 | **置灰** + 提示「该模式需服务端换票，请用 secure 方案」 |

示例里密钥一律用占位符（`<SSO_SECRET>` / 环境变量），不落真实密钥；`required` 时 `iframe`/`widget` 仍保留可见但不可复制，避免用户误以为功能缺失。

### 4.3 为什么不用 Sa-Token 3-B

3-B（jjwt→Sa-Token + Redis 会话）的触发条件之一是「C 端登录立项」。本方案**刻意可以不含服务端会话**：客户身份由 Embed token（短 TTL）+ passport 校验构成，与后台 JWT 链互不干扰。若后续需要多端会话管理（强制下线/设备列表），再把 3-B 作为独立批次。

## 5. 记忆与隐私（本方案的核心约束）

**记忆归属**：`memory_subjects.subject_id = customer:<customerId>`，`memory_items` 同列。租户维度仍由 `tenant_id` 承担，两层正交：

> **前缀为什么是 `customer` 而不是 `embed_customer`**：`subject_id` 由「主体类型 + id」拼成（`MemoryScopes.storageId`），而客户身份按设计**跨渠道**——绑定 IM 后与 widget 共用同一份记忆。仓库现有的 `embed_channel` / `embed_session` / `embed_visitor` 描述的是「这一次接入用什么凭据」，都是短期可再生身份；`customer` 是长期实体（`customers` 表）。把接入方式写进稳定身份，等 IM 侧复用时会自相矛盾，且改名要重写全部 subject 字符串。来源信息保留在会话面（`sessions.embed_visitor_id`、渠道 id），不进身份前缀。

| 场景 | tenant_id | subject_id |
|---|---|---|
后台员工 | 企业租户 | `web_user:<userId>` |
IM 用户（未绑） | 企业租户 | `im_user:<platform>:<ch>:<uid>`（现状） |
IM 用户（已绑） | 企业租户 | `customer:<customerId>` |
widget 访客（未登录） | 企业租户 | `embed_visitor:<visitorId>`（现状延续） |
widget 客户（已登录） | 企业租户 | `customer:<customerId>` |

**宿主不可读客户私人记忆**——用「没有入口」而不是「靠过滤」实现：
1. 记忆读接口的入参**只接受当前主体**，不接受任意 `subjectId`——现状由 `MemoryScopes.resolve()` → `storageId(principal)` 从会话主体推导（`memory/service/MemoryScopes.java`），C 端只需在该方法新增 `customer` 分支；新增分支后加守卫测试钉住「不接受外部传 subjectId」；
2. 管理后台「客户管理」只提供账号维度操作（列表/禁用/配额/解绑），**不提供**「按客户查看记忆」的端点；
3. 客服/运营如需排障，只能拿到聚合统计（条数/最后活跃），不含 content；
4. 加一条源码守卫：`customer` 管理面不得 import `memory` 域的读服务（沿用模块图守卫口径）。

> 边界说明：宿主仍可**看到会话消息**（会话属于租户的业务数据），这与「私人记忆不可读」是两件事——消息是交付内容，记忆是跨会话画像。此差异需在客户侧隐私文案里写明。
>
> **删除语义（拍板）**：删除 customer 时同一事务硬删其记忆（`memory_subjects` / `memory_items` / 记忆向量）；会话与消息默认保留（租户业务数据），删除确认框提供「同时删除该客户的会话」可选项。删除后同一宿主用户再次登录会**新建** customer（记忆从空开始）。

## 5.1 客户自助查看/管理自己的记忆（预留，不在 C1~C5 范围）

**结论：结构上零障碍。** 记忆本来就按主体隔离——客户看自己的记忆，就是用自己的令牌读 `customer:<customerId>` 这一个 subject，不需要新表、不需要新的隔离机制。

**落点（三件，按依赖顺序）**

| 层 | 做法 |
|---|---|
端点 | 挂 `/api/v1/embed/{channelId}/memory/**`（复用 Embed 认证与过滤器已设的 `CUSTOMER` 主体）。**不要**挂 `/api/v1/customers/{id}/memory`：那既是管理面路由（会被隔离守卫 M3 拦下），语义上也错——管理面代表宿主，自助面代表客户 |
开放面 | 只读 + 删自己：`GET settings / items / topics`、`DELETE items/{id}`、`DELETE items`（清空）、`POST items/{id}/reject`。**不开放**任何接受 `subjectId`/`customerId` 参数的形状——主体只能由令牌推导 |
前端 | 挂件「我的记忆」抽屉：复用 console 记忆页的展示组件（`MemorySettings.vue` 的列表/主题分组部分下沉为 `shared-ui`，数据获取留在 widget） |

**顺带可给的两个能力（同一 subject 就能实现）**：导出为 JSON、一键清空自己的记忆。

**边界不变**：宿主仍无入口（M3 守着客户域不得出现 memory 路由）；客户只能读自己（`MemoryScopes` 不接受外部 scope）。建议增加一条守卫：embed 侧 memory 端点的请求参数里不得出现 `subjectId` / `customerId`。

**代价**：路由策略登记 + 复用现有 `MemoryCatalogOps`（读/删已具备）+ 前端抽屉。**不需要新表、不改数据模型**。

## 6. IM 绑定

- 绑定入口两个：① 客户在挂件内「绑定微信/飞书」扫码；② 宿主后台按手机号匹配批量绑定（可选）。
- 绑定后：IM 消息进入同一 `customer`，记忆主体从 `im_user:*` **迁移**到 `customer:*`（一次性搬运 subject 行 + items 的 subject_id，保留 source 记录）。
- 未绑定 IM 用户：完全维持现状，不强制注册（避免拉高使用门槛）。

## 7. 管理后台「用户管理」（C 端客户）

**入口位置（结论）**：不新增顶级侧栏项（侧栏只有 知识库 / 智能体 / 对话 / 设置 四级）。放在
**设置 → 工作区 分组**，紧跟「成员管理」之后：

```
设置
├── 账户      : 常规 / 用户信息 / 我的记忆
├── 工作区    : 空间信息 / 成员管理 / 客户管理 ← 新增 / 聊天记录 / 记忆
├── 模型与运行 : ...
├── 发布集成  : ...
├── 数据与扩展 : ...
├── 系统管理  : ...
└── 平台      : ...
```

- 路由复用现有 `/platform/settings?section=customers`（与 `members` 同款深链，兼容旧 URL 重定向不必改）；
- 可见性跟随 `members`（`tenant admin`），`canSeeSection('customers')` 与 `members` 同一档；
- 菜单名用「**客户管理**」，员工侧保持「成员管理」，避免两套"用户"。

**能提供的功能（全部不含内容读取）**

| 分组 | 功能 |
|---|---|
| 列表 | 分页/检索：宿主用户标识（脱敏）、显示名、状态、来源渠道、绑定 IM、最近活跃、会话数、记忆条数（仅计数）；按创建时间/活跃度排序 |
| 详情 | 基本信息（脱敏标识、passport kind、创建时间、来源渠道）、统计（会话数/消息数/记忆条数/最后活跃）、配额使用、IM 绑定列表 |
| 账号操作 | 禁用/启用（禁用后不能发起新会话，历史不受影响）、改配额（会话数/消息数/存储）、重置身份绑定（宿主换了 user id 时重新归并到同一 customer） |
| 绑定操作 | 解绑 IM、手动绑定 IM（按平台用户 id）、重置 SSO 密钥（渠道维度） |
| 删除 | 软删账号 + **同步硬删记忆**（二次确认，需输入客户标识）；可选「同时删除该客户的会话」 |
| 批量 | 批量禁用、批量删除（需二次确认 + 逐条列出影响面） |
| 审计 | 所有管理操作写入 audit 域（操作人/时间/对象/动作/变更前后），可在审计日志按对象筛选 |
| 权限 | 仅 `tenant admin`（owner/admin）；客服/普通成员不可见 |

**明确不提供**：查看/导出记忆内容、查看会话消息内容、代客户登录、跨租户查询客户。

## 8. 路由与 RBAC

- 新端点前缀 `/api/v1/customer/**`（管理面，`tenant admin` 可访问）与 `/api/v1/embed/customer/**`（客户自助，走 Embed token）。
- `RoutePolicyInterceptor` 的规则表新增两类：管理面按角色、客户面按 token kind；**不放行**任何「客户可读管理面」的组合。
- 守卫：`check-route-policy.py` 的对照表同步（新增路由必须登记，公开路由必须显式）。

## 9. 分批（建议顺序，每批独立可验证）

| 批 | 内容 | 验收 |
|---|---|---|
| `C0` ✅ | 本文评审 + 表结构设计确认（不落 DDL） | 拍板记录进 HANDOFF |
| `C1` ✅ 2026-11-24 | `passport` + `customer` 两表 DDL + 实体 + 仓储 | 表数 55→57 · `check-schema-parity` 绿 · H2 建表实测 25/25 · 全量守卫绿 |
| `C2a` ✅ 2026-11-24 | 渠道 `authMode`/`ssoSecret` 两列 + 契约面（响应 `authMode`/`hasSsoSecret`、公开配置 `authMode`、请求接受 `authMode`） | 11 份金片补键并签字（1339 份基线）· OpenAPI 快照重录 · 50 守卫绿 · 前端 837/837 |
| `C2b-1` ✅ 2026-11-24 | SSO 密钥生命周期（`rotate-sso-secret` 端点）+ 客户令牌校验器（`SsoCustomerToken`） | 单测 7/7；OpenAPI 快照重录；50 守卫绿 |
| `C2b-2` ✅ 2026-11-24 | `exchange` 加可选 `customerToken`；新增 `POST /api/v1/embed/{id}/identify`；会话令牌绑定 {渠道, 客户}；主体 `PrincipalTypes.CUSTOMER` | 匿名路径金片逐字节不变（渠道 5/5 绿）· 新增单测 10/10 · 守卫全绿。**端点级金片（带 customerToken 的 exchange / identify）尚未加**，随 C3 记忆切换一起补 |
| `C3` ✅ 2026-11-24 | 记忆主体切换 + 隔离守卫（宿主不可读） | **实测**：主体切换零代码——`MemoryScopes.resolve()` 由主体类型推导，`CUSTOMER` 直接得 `customer:<id>`（`MemoryCustomerSubjectTest` 3/3：客户/匿名访客/去空白与空 id）；新增守卫 `scripts/check-customer-memory-isolation.py`（M1 客户域不得 import 记忆域、M2 记忆域不得 import 客户域、M3 客户面不得映射含 memory 的路由）并接入 `run-guards.sh`，三条各自做过红态探针 |
| `C4` | IM 绑定 + `im_user` → `customer` 记忆迁移 | 迁移幂等（重跑不重复）；绑定/解绑回归 |
| `C5` | 管理后台「客户管理」分区（前端；端点级金片「带 customerToken 的 exchange / identify」随本批补） | 手工冒烟：列表/禁用/配额/解绑；无记忆读取入口 |

**每批边界**：不改 `users` 语义、不改现有 embed 未登录契约、不动后台 JWT 链。

## 10. 风险与未决

| 风险 | 处置 |
|---|---|
| 客户身份跨租户（同一人在两家企业） | passport 全局 + customer 每租户一条；记忆按 customer 隔离，不跨租户合并 |
| 记忆从 `im_user` 迁移错绑 | 迁移前要求手机号/平台 id 双匹配；迁移脚本干跑 + 抽样核对；失败回滚到原 subject |
| 宿主绕过管理面直查数据库 | RLS + 系统通道白名单（与 W6 D2 结论一致）；客户面读接口不接受 subjectId 参数 |
| Embed token 被伪造 | 沿用现有签名与 TTL；customerId 只在服务端校验通过后写入，不接受前端自带 |
| 配额执行点 | 会话创建与消息发送两个切面；超限返回 429（新增错误码需金片签字） |

**已拍板（2026-11-24）**

1. **一期只做宿主 SSO 回填，不做手机号验证码**——宿主用自己的账号体系，登录态由宿主后端签发；实现见 §4.2。
2. **删除客户时同步删除记忆**——同一事务内硬删该 customer 的 `memory_subjects` / `memory_items` / 记忆向量；会话与消息作为租户业务数据默认保留（删除确认框提供「同时删除该客户的会话」可选项）。
3. **不做客服排障通道**——不提供任何「按客户查看记忆/会话内容」的入口；管理面只到计数与账号操作。

## 11. 明确不做

- 不合并 `users`（已否决）。
- 不做 C 端跨租户通用账号（一人多租户各自独立记忆）。
- 不做客户侧密码体系（验证码/SSO 即可，避免第二套密码治理）。
- 不把 C 端接入后台 RBAC 角色表（customer 永无租户成员角色）。
