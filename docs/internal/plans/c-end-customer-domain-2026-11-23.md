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

**示例代码放哪（现有位置，只扩展不新开）**：代码区的三个生成器都在 `packages/chat-kit/src/api/embed/index.ts`——`buildSecureServerNodeExample` / `buildSecureServerGoExample` / `buildSecureWidgetSnippet`（`secure` tab 的 node/go 二级 tab 已在用）。改造口径：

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
> **删除实现**：客户管理面的 `DELETE` 先调记忆擦除端口（`customer.api.CustomerMemoryErasurePort`，实现在 `memory.adapter`）清空 `customer:<id>` 的条目/向量/主题/文档亲和度/主体行，再软删客户。跨域只经 `customer.api`，隔离守卫 M2 对这一条明确放行、其余 `customer.*` 仍禁。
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

## 6. IM 绑定（⏸ 暂缓实现，2026-11-24 拍板）

**决定：暂不实现 C 端用户的 IM 绑定。** 已落地的三个批次（C4a 绑定表 / C4b-1 绑定码 / C4b-2a 挂件侧端点）与工作区的 C4b-2b（IM 侧 `/bind` 与主体切换）**全部回退**，代码与表结构回到 C3 状态（迁移文件只剩 V1~V5，表数 57）。

**为什么回退**：① 绑定体验不达预期——`/bind 码` 要求用户切到 IM 手打 8 位码；② 扫码方案只能覆盖微信/企微/飞书/钉钉，其余平台（Slack/Telegram/Mattermost/QQ）无用户级扫码授权，做出来是两套割裂体验；③ 微信现有扫码是「登录 bot」语义，直接复用会影响正在服务的渠道凭据。

**保留价值**：下面三节是完整的调研与设计结论，重启时直接可用，不必重做评估。

### 6.1 绑定冲突：不自动转移（2026-11-24 定）

**记忆归属**：记忆挂在 `customerId`（subject `customer:<id>`）上，**不挂在绑定关系上**。绑定只是一条「平台账号 → 用哪个主体记账」的路由。因此：

- 转移绑定**不会**搬走历史记忆：老的 `customer:<A>` 记忆仍属 A，一点不动；
- 真正的风险在**未来**：绑定转移后，该平台账号的新消息会记到 `customer:<B>` 名下。若平台账号已换了真人（离职、微信号被回收），B 会收到别人的对话，A 则无声失去 IM 连续性；
- 所以**不做自动转移**：`bind` 遇到「该平台账号已绑其他客户」返回冲突，管理面提示走显式两步「解绑 → 重绑」，每步都进审计。解绑只软删绑定行，**不动任何记忆**。

**允许的例外**：同一人因宿主换了 user id 而产生第二个 customer 时，属「同一人合并」，由管理面用显式操作（先解绑再绑到新 customer，或后续提供「合并客户」），并在确认框写明「历史记忆不合并」。

### 6.2 多平台绑定设计：两个统一物，不给每个平台写一套

仓库现有 **9 个 IM 平台**适配器（`channel/channel/`：dingtalk / feishu / mattermost / qqbot / slack / telegram / wechat / wecom / yunzhijia），授权模型差异极大（企微与飞书要企业应用，Telegram 只要 bot token，QQ 走开放平台）。若按平台写绑定回调，会变成 9 份逻辑。收敛成两个统一物：

**① 统一身份键（已存在，零改动）**：`IncomingMessage` 已统一给出 `platform` + 渠道 + `userId`，所以绑定表的键就是 `(tenant_id, platform, channel_id, platform_user_id)`——C4a 已按此建表。**新增平台只要实现 adapter，绑定时自动可用**。

**② 统一绑定码（新增一张表，替代各平台 OAuth 回跳）**

| 方向 | 流程 |
|---|---|
挂件发起（主路径） | 客户登录挂件 → 「绑定 IM」→ 得到 6 位一次性码（TTL 10 分钟）→ 在 IM 里给机器人发 `/bind 123456` → 后端按 `(platform, channel, userId)` + 码落绑定 |
IM 发起 | 在 IM 发 `/bind` → 机器人回一条带码的深链 → 客户在挂件输入码 → 落绑定 |

同一张码表支撑两个方向。表结构：`customer_binding_codes(id, tenant_id, customer_id, code_hash, expires_at, consumed_at, attempts, created_at)`——只存哈希、一次性消费、限尝试次数（防爆破）。

**③ 平台能力表（可选增强，不做主路径）**

```java
record BindingCapabilities(boolean supportsPhone, boolean supportsUnionId, boolean supportsProactivePush) {}
```
- 能拿到手机号/unionid（企微 / 飞书 / 钉钉）→ 额外支持「按手机号批量匹配」；
- 拿不到（Telegram / Slack / Mattermost / QQ）→ 只用绑定码；
- 代码按**能力**分支，不按平台名 switch——新增平台只填能力表。

**④ 已定语义**：一客户可绑多平台（一客户多行绑定）；一平台账号只能绑一个客户（C4a 唯一索引）；冲突不自动转移（§6.1）；解绑软删、不动记忆。

**落地顺序**：C4b 先做「绑定码 + 企微/飞书两条链路」（这两家 adapter 最完整、企业场景最主要），其余平台按能力表接入，绑定代码不再改动。

### 6.3 扫码绑定可行性评估（2026-11-24，调研）

**结论：可行，但必须分两档**——只有部分平台提供「扫码授权」，其余平台拿不到扫码入口。绑定码保留为兜底，否则 Slack / Telegram / Mattermost 用户会被挡住。

**现有基础（实测）**

| 已有 | 说明 |
|---|---|
微信扫码链路 | `POST /api/v1/wechat/qrcode`（出二维码）+ `POST /api/v1/wechat/qrcode/status`（长轮询，`wait/scaned/confirmed/expired`），`confirmed` 时返回 `ilink_user_id`；实现见 `WechatQRCodeService` |
绑定表 | `customer_im_bindings` 与平台无关（C4a），扫码拿到的 `platform_user_id` 直接落这张表，零结构改动 |
绑定码 | C4b-1 已具备（8 位、10 分钟、CAS 消费），天然作为不能扫码的平台兜底 |

**平台能力矩阵（9 家）**

| 平台 | 扫码绑定 | 说明 |
|---|---|---|
微信（iLink） | ✅ 现成 | 复用现有二维码 + 状态轮询，取 `ilink_user_id` |
企微 wecom | ✅ 需配置 | 扫码登录 OAuth（AppID/Secret/回调域名），授权码换 `userid` |
飞书/ Lark | ✅ 需配置 | 扫码登录 OAuth，换 `open_id` |
钉钉 dingtalk | ✅ 需配置 | 扫码登录 OAuth，换 `staffId` |
QQ（qqbot） | ⚠️ 资质 | 开放平台扫码登录，需企业资质审核 |
Slack | ❌ | 只有网页 OAuth 安装流，App 内无扫码 |
Telegram | ❌ | QR login token 仅官方客户端支持，第三方实现不稳定 |
Mattermost | ❌ | 自建站点账号体系，无扫码 |
云之家 yunzhijia | ❌ 建议下线 | 非主流，实测 34 个文件引用（adapter 包 8 文件 + 平台枚举 + wiring + 前端选项 + 文档） |

**推荐 UI 形态**：embed 设置 → 「绑定 IM」→ 平台列表（仅列出当前渠道已配置的平台）：
- 可扫码的平台 → 直接进二维码页（自动轮询 + 倒计时 + 成功后回显绑定的 IM 昵称）；
- 不可扫码的平台 → 折叠成「用绑定码绑定」，复用现有 `/bind` 能力。

**后端需要新增**：一张 `customer_binding_sessions`（`tenant/customer/platform/state/expires_at`，二维码与跳转两条路共用）+ 两个 embed 端点（`POST .../binding-sessions`、`GET .../binding-sessions/{id}`）；微信复用现有服务但**不复用 bot 登录语义**（只要 `ilink_user_id`，不落 `bot_token`）；企微/飞书/钉钉各一个 `ImBindingOAuthProvider`（authorizeUrl + exchange → platformUserId）。

**前置条件与风险**：公网回调域名、各平台应用审核；`platform_user_id` 对齐差异（微信 openid/unionid、企微 userid、飞书 open_id）；二维码被他人扫的窗口风险 → 短 TTL + 一次性 + 绑定成功页显示「已绑定到哪个客户」，允许立即解绑。

**能否复用 console 现有「渠道绑定」流程？（2026-11-24 结论：不能完全复用）**

两者绑的对象不同：console 的绑定是**渠道 ↔ 机器人凭证**（AppID/Secret/token/回调 URL，落 `im_channels.credentials`，jsonb 且加密落库）；我们要的是**IM 用户 ↔ 客户**（拿 `platform_user_id`）。

| console 现在有的 | 能否用于用户绑定 |
|---|---|
各平台凭证表单（wecom/feishu/slack/telegram/dingtalk/mattermost/qqbot/yunzhijia） | ✅ **可复用其产物**：绑定流程要调平台 API 换 userid，AppID/Secret 直接按 `(tenant, channel, platform)` 从 `im_channels.credentials` 读，不让用户重填 |
微信扫码（`/api/v1/wechat/qrcode` + `/status`） | ✅ **可复用**：二维码生成 + 长轮询 + `confirmed` 里的 `ilink_user_id`，正是绑定要的东西 |
其余 8 家的「绑定」 | ❌ 只是"去平台后台复制密钥、填回调地址"的表单，平台侧没有"取当前用户身份"的动作，复用了也拿不到 userid |

**渠道与 bot 是 1:1（实测）**：`bot_identity` 由凭据拼成（微信 = `wechat:<ilink_bot_id>`），`im_channels` 上有**全局唯一**部分索引（`deleted_at IS NULL AND bot_identity <> ''`，不带 tenant），保存时 `checkDuplicateBot` 抛 409「each bot can only be connected to one channel」。⇒ 一个渠道只能挂一个微信；一个微信也只能挂一个渠道（跨租户同样不行）；一个租户可以有多个微信渠道，各绑不同号。

**一个关键语义差异（决定"不能完全复用"）**：console 的微信扫码是 **登录 bot**——`confirmed` 返回 `botToken / ilinkBotId / ilinkUserId`，前端随后把它们写进渠道凭据。若把它直接用于「用户绑定」，会顺带重登该渠道的 bot、覆盖既有凭据，可能影响正在服务的会话。绑定需要的是**用户级授权**（拿到 `ilink_user_id` 即可，丢弃 bot 凭证），且二维码必须由**当前挂件渠道对应的那个 bot**发起，否则绑定身份与消息渠道对不上。

**若想真正做到"一套跑通"**：把微信扫码抽成通用的**扫码会话**（`qr_login_sessions`，用途枚举 `channel` / `customer_binding`），console 建渠道与 widget 绑定都消费它，`confirmed` 之后各自决定"拿这个身份做什么"（建渠道 → 存 bot 凭证；绑定 → 落 `customer_im_bindings`）。这是唯一能把"复用"做实的方式，代价是要改 console 现有微信建渠道流程（有契约金片与前端回归）。

**建议排期**：B1 绑定会话 + 微信扫码（现成能力，最快见效）→ B2 企微/飞书 → B3 钉钉/QQ（按客户需求）→ 云之家下线（独立小批：先前端选项与文档，再删 adapter 与 wiring）。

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
| `C3` ✅ 2026-11-24 | 记忆主体切换 + 隔离守卫（宿主不可读） | **实测**：主体切换零代码——`MemoryScopes.resolve()` 由主体类型推导，`CUSTOMER` 直接得 `customer:<id>`（`MemoryCustomerSubjectTest` 3/3：客户/匿名访客/去空白与空 id）；新增守卫 `scripts/checks/check-customer-memory-isolation.py`（M1 客户域不得 import 记忆域、M2 记忆域不得 import 客户域、M3 客户面不得映射含 memory 的路由）并接入 `run-guards.sh`，三条各自做过红态探针 |
| `C4` ⏸ **已回退**（2026-11-24） | IM 绑定 + `im_user` → `customer` 记忆迁移 | 实施后回退：绑定体验（手打码）与扫码覆盖面（仅 4 家）不达预期；`C4c` 实测也无迁移对象（IM 链路 0 处 memory 引用，主体是共享的 `im_user:system-<tid>`）。设计与可行性见 §6.1~6.3 |
| `C5a` ✅ 2026-11-24 | 管理面后端 API：`GET /api/v1/customers`（分页/状态过滤）、`GET /api/v1/customers/{id}`、`PUT /api/v1/customers/{id}`（展示名/配额/启停） | **实测**：标识脱敏单测 2/2；路由 390 条无缺口；OpenAPI 快照重录；51 守卫绿 |
| `C5b` ✅ 2026-11-24 | 前端「设置 → 工作区 → 客户管理」分区：列表（检索/状态筛选/总数）、启停 switch、配额与显示名编辑、删除二次确认（提示同步清记忆） | **实测**：分区登记进 navItems/navGroups/canSeeSection（`customers: admin`）；`settingsNavGroups` 守卫通过；7 语言包各补 21 键、`localeKeyAudit` 键对齐通过；根测试 837/837；console build 绿；前端契约键基线 49 无新增 |
| `C5c` ✅ 2026-11-24 | 删除客户 + 记忆硬删：`DELETE /api/v1/customers/{id}`，先擦记忆再软删客户（擦除失败则客户保留可重试）；擦除覆盖条目 → 向量 → 主题 → 文档亲和度 → 主体行 | **实测**：擦除端口 `customer.api.CustomerMemoryErasurePort` + 记忆域适配器；隔离守卫 M2 放行 `customer.api`（其余 customer 包仍禁），红态探针：记忆域 import `customer.service` → 红，还原 → 绿；记忆/客户测试 **187/187**；51 守卫绿 |
| `C5d` ✅ 2026-11-25 | 端点级金片：带 `customerToken` 的 `exchange` + 登录改归/当前身份面（claim/viewer/exchange-customer 共 9 份，见 [embed-login-mode-sso-remediation-2026-11-24.md](embed-login-mode-sso-remediation-2026-11-24.md) L2/L4）；`identify` 端点在 L4 被移除（与 exchange 重复） | 金片新增并签字（1364）；匿名路径行为零变化（响应值零变化，仅金片所在渠道 authMode 变 upgradeable 的键值如实更新） |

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
