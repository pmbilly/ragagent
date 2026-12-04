# 挂件登录模式与宿主 SSO 收口方案

> **状态**：待执行。2026-11-24 评审后整理，承接 [C 端客户域方案](c-end-customer-domain-2026-11-23.md)：
> 其 §3.0（渠道配置）、§4.2（宿主 SSO 回填）与 §9 的 `C5d` 以本文为准，其余章节不变。
> 文中行号对应 2026-11-24 的工作区（含未提交改动）。所有结论来自静态阅读，未做运行时实测；`F10`（白名单）需要 `L0` 先实测确认。

## 0. 摘要

宿主后端用每渠道一把的密钥签发短期身份断言，再换成服务端可控的会话票，这个骨架保留。要修的是三件事：

1. **登录模式目前只是配置。** 后端对 `authMode` 没有任何一处判定，`required` 对访客没有约束力；挂件没有登录实现。
2. **客户身份进了聊天路径就丢了。** 会话门把客户主体覆盖成会话主体，客户既不写、也读不到自己的记忆；会话访问也不校验归属。
3. **密钥与接入示例不达安全基线。** 三列密钥明文落库，SSO 密钥对 VIEWER 可读；宿主示例的鉴权闸门不校验任何东西，也没有身份模式必需的签名步骤。

方案分十批（§6），**L1–L9 已全部执行完毕**（2026-11-25，13 提交，verify 4353/0/0、守卫 54、金片 1366、前端 841）。余留：生产 nginx 需 `nginx -s reload` 使 L9 的 frame-ancestors 生效；审计动作展示名待租户级审计 UI 立项（消费面缺失，见 §9）。**追加 UI 优化（14 提交）**：required 切换确认弹窗对齐全局惯例（短标题 header + 正文 body + warning 主题 + 右上角关闭，新键 `authModeRequiredTitle`）；SSO 卡片显隐与嵌入片段凭据置灰改为**表单先行**——切「登录模式」立即联动，不必先保存。追加反馈批：密钥卡片收敛为「轮换 / 吊销旧密钥」两个操作（删除语义重叠的「轮换并立即作废」，吊销图标回归 lock-off）；SSO 脱敏打点与渠道密钥同规则（全量长度）。

## 1. 拍板记录（2026-11-24）

| 编号 | 决定 |
|---|---|
| `D1` | SSO 密钥 **ADMIN 可回显**；`sso_secret` / `sso_secret_prev` / `webhook_secret` 经 `CryptoService` 加密存储 |
| `D2` | 登录后把**该访客在本渠道的全部历史会话**改归客户，不只是当前会话 |
| `D3` | 客户身份断言用**标准 JWS**（HS256），替换自定义的两段式格式 |
| `D4` | 身份模式（`upgradeable` / `required`）**一律走 tokenEndpoint**；iframe 片段与纯 widget 片段只支持匿名 |
| `D5` | 装载器增加**只递票**模式；控制台标签改为**接入形态 × 凭据方式** |
| `R1` | 续期**不加 refresh token**，由宿主 tokenEndpoint 重新签发。**待确认**，本文按此编写 |

## 2. 现状与问题

### 2.1 三端进度

| 端 | 已完成 | 缺口 |
|---|---|---|
| 配置 | `auth_mode` 三态；`sso_secret` / `_prev` / `_prev_expires_at`（V5、V9） | 非法值静默回落 `anonymous`；身份模式不校验密钥是否存在 |
| 后端 | `exchange` 可带 `customerToken`；`identify`；验签器；轮换、吊销端点（ADMIN） | `authMode` 零处执行；没有端点级金片 |
| 控制台 | 登录模式下拉；密钥卡片（显示 / 复制 / 轮换 / 吊销） | 密钥 VIEWER 可读；`required` 下 iframe / widget 片段未置灰；示例没有签名代码 |
| 挂件 | 无 | 不认识 `authMode` / `customerToken`；取不到票时面板空白 |

### 2.2 问题清单

级别：`P0` 功能可用之前必须处理，`P1` 功能做完之前应处理，`P2` 打磨项。

| 编号 | 级别 | 问题 | 证据 | 批次 |
|---|---|---|---|---|
| `F1` | P0 | `authMode` 只存不罚，`required` 可被匿名票直接绕过 | `ChannelAuthModes` 只被 `EmbedChannelService:252/314/575`、`EmbedChannelRows:100` 引用 | `L4` |
| `F2` | P0 | 客户主体在会话门被覆盖成 `EMBED_SESSION`，聊天时不写、也读不到客户记忆 | `EmbedChannelController:362-366`；`MemoryWriteGate:24-28`；`MemoryScopes:37-41` | `L2` |
| `F3` | P0 | 会话访问不校验归属；句柄签名用公开的渠道密钥即可计算 | `EmbedChannelController:341-356`；`EmbedSessionOps:58` | `L2` |
| `F4` | P0 | SSO 密钥明文对 VIEWER 可读 | `EmbedChannelRows:118-119`；`EmbedChannelMgmtOps:101`；`RbacRoutePolicies:517`；`AgentEmbedChannelPanel.vue:439-448` | `L1` |
| `F5` | P0 | 挂件没有登录实现；取不到票时面板空白，宿主收不到事件 | `useEmbedBridge.ts`；`EmbedPage.vue:3-10` | `L6` |
| `F6` | P1 | 四处失败方向都是放行：令牌无效静默成匿名；旧密钥无到期时刻即长期有效；非法 `authMode` 回落匿名；客户停用不生效 | `EmbedChannelPublicOps:113-120`；`SsoCustomerToken:96-97`；`ChannelAuthModes:24-27`；`CustomerAccountService:44-52` | `L1` `L4` |
| `F7` | P1 | 轮换生命周期：二次轮换静默丢弃更早的密钥；无立即切断路径；整行读写；无审计 | `EmbedSsoSecretOps:33-62`；渠道包内没有任何审计写入 | `L1` |
| `F8` | P1 | 挂件续期用渠道密钥换票，请求体为空，换回匿名票 | `useEmbedBridge.ts:298-311` | `D4` + `L6` |
| `F9` | P1 | 安全模式下所有换票来自宿主后端同一个 IP，按 IP 限流误伤 | `EmbedAuthFilter:119-126`；`ragagent-widget.js:581-616` | `L5` |
| `F10` | P1 | 跨域嵌入时 API 请求的 Origin 是嵌入域名，白名单对不上宿主域名（待实测） | `EmbedAuthFilter:190-214` | `L0` `L9` |
| `F11` | P1 | 示例代码：鉴权闸门不校验内容；没有 JWS；没有未登录分支；残留 `weknora` 路径；Go 无超时；Node 异常未兜 | `chat-kit/src/api/embed/index.ts:782-837` | `L7` |
| `F12` | P1 | 取票是 GET，没有 `no-store` | `ragagent-widget.js:170-174`；两段示例 | `L5` `L7` |
| `F13` | P2 | 断言字段没有长度与形态校验，超长直接 500 | `SsoCustomerToken:107-124`；V4 的 `varchar(255)` / `varchar(500)` | `L3` |
| `F14` | P2 | 自定义令牌格式，宿主用不了现成的库 | `SsoCustomerToken` | `L3` |
| `F15` | P2 | `exchange` 与 `identify` 做同一件事 | `EmbedChannelPublicOps:80-110` | `L4` |
| `F16` | P2 | 注释与代码矛盾；孤儿 record | `EmbedChannelMgmtOps:179`；`EmbedChannelService:380/412`；`AgentEmbedChannelPanel.vue:1191-1192` | `L1` |
| `F17` | P2 | 没有宿主接入文档；三个演示页都用静态渠道密钥 | `docs/15`；`frontend/public/*-demo.html` | `L8` |

另：`webhook_secret` 目前只写不读。渠道包内除行视图的 `hasWebhookSecret` 外没有读点，事件转发不签名。

## 3. 目标语义

### 3.1 三张票

| 票 | 签发方 | 持有者 | 有效期 | 作用 |
|---|---|---|---|---|
| 渠道密钥 `em_` | RAGAgent | 页面（公开凭据）或宿主后端（安全取票） | 长期 | 换匿名会话票；给会话句柄签名 |
| 身份断言 JWS | 宿主后端 | 只在宿主后端与 RAGAgent 之间 | 不超过 5 分钟 | 证明「这是客户 X」 |
| 会话票 `ems_` | RAGAgent | 挂件 | 30 分钟 | 每个请求的凭据 |

续期没有第四张票。挂件在有效期 80% 时向宿主 tokenEndpoint 重新取票，宿主后端重新签一张 JWS 再走一次 `exchange`。

因为身份模式只走 tokenEndpoint（`D4`），JWS 不进浏览器，所以不需要 `jti` 防重放。

### 3.2 登录模式 × 身份断言

| `authMode` | 不带断言 | 断言有效 | 断言无效 |
|---|---|---|---|
| `anonymous` | 匿名票 | 匿名票，响应带 `identityRejected` | 匿名票，响应带 `identityRejected` |
| `upgradeable` | 匿名票 | 客户票 | 匿名票，响应带 `identityRejected` |
| `required` | 403 `customer token required` | 客户票 | 401 `invalid customer token` |

`identityRejected` 是 `exchange` 响应上的可选键，值是原因码（§4.3）。它让宿主后端能发现签名配错了，又不打断聊天。

会话票入口（过滤器）在 `required` 渠道上的规则：

- 客户会话票：放行。
- 渠道密钥：只放行 `POST /exchange` 与 `GET /config`，其余 403 `customer token required`。
- 匿名会话票：403 `customer token required`。控制台预览用的会话票除外（§4.5）。

渠道从匿名切到 `required` 后，已签发的匿名票立即失效，不用等 30 分钟。

### 3.3 接入形态 × 凭据方式

| | 公开渠道密钥 | 安全取票 |
|---|---|---|
| 浮窗 | 现有 widget 片段 | 现有安全片段 |
| 内嵌 iframe | 现有 iframe 片段 | 新增：只递票片段 |

登录模式不是 `anonymous` 时，「公开渠道密钥」置灰。

这条约束落在控制台与装载器，服务端不强制区分：持有渠道密钥与 SSO 密钥的宿主仍然可以自己换到客户票。

### 3.4 密钥生命周期

- 生成：创建身份模式的渠道时自动生成；也可以在控制台手动轮换。
- 轮换：当前密钥降为 prev，默认 24 小时过渡；可指定 `graceSeconds`，`0` 表示不保留。
- 二次轮换：更早的 prev 被丢弃，响应与界面都要明示。
- 吊销：立即清空 prev。
- 回显：仅 ADMIN，走独立端点，写审计。
- 过渡窗口：到期时刻为空视为不可用。

## 4. 设计

### 4.1 数据模型（`V10`）

```sql
-- V10__embed_secret_encryption.sql
ALTER TABLE public.embed_channels
    ALTER COLUMN sso_secret TYPE text,
    ALTER COLUMN sso_secret_prev TYPE text,
    ALTER COLUMN webhook_secret TYPE text;

-- 代码侧不再把空到期时刻当作长期有效，给早于该语义的行补一个到期时刻
UPDATE public.embed_channels
   SET sso_secret_prev_expires_at = updated_at + interval '24 hours'
 WHERE sso_secret_prev IS NOT NULL AND sso_secret_prev_expires_at IS NULL;
```

- 密文比明文长。46 位的密钥加密后约 106 字符，原列 `varchar(128)` 放不下更长的值。
- 存量行不在 SQL 里加密（AES-GCM 无法在库里做）。功能未发布，生产库没有身份模式的行；开发库里的明文行处理方式见 §8。
- `sessions` 不改表。V2 的 `embed_visitor_id` 与 V8 的 `customer_id` 已够用；改归语句走 `idx_sessions_tenant_embed_visitor`。
- `TestSchema.java` 里这三列同步改为 `VARCHAR(1024)`，保持与迁移一致。

Redis 会话票的值增加一段：`channel|customer|kind`。`kind` 目前只有 `p`（控制台预览）一种非默认值。读取兼容一段式与两段式的旧值。

### 4.2 密钥加密

- 新增 `EmbedSecretCodec`（`channel.service`），包住 `CryptoService` 的加解密。
- **实体里永远是密文。** 渠道行在每个公开请求上都被整行加载，并挂在 request attribute 上，所以不在读实体时解密。
- **写入点加密**：轮换、创建时自动生成、更新 `webhookSecret`。轮换时 prev 直接复制密文，不解密再加密。
- **只有两个读点解密**：`exchange` 验签、管理面回显。`webhook_secret` 目前没有读点。
- **严格模式**：
  - 带 `enc:v1:` 前缀：解密；解不开抛异常。
  - 不带前缀且部署配置了 `SYSTEM_AES_KEY`：视为损坏，按未配置处理并记日志。
  - 不带前缀且未配置密钥：原样返回，与平台「不假装加密」的口径一致。
- `hasSsoSecret` 等布尔判断看密文非空。

### 4.3 身份断言 JWS

用 `CustomerIdentityToken`（`channel.support`）替换 `SsoCustomerToken`，基于 classpath 上已有的 jjwt 0.12.6。

| 位置 | claim | 必填 | 规则 |
|---|---|---|---|
| 头 | `alg` | 是 | 必须是 `HS256`，其余一律拒绝 |
| 载荷 | `aud` | 是 | 等于渠道 id |
| 载荷 | `sub` | 是 | 1–128 字符，无控制字符 |
| 载荷 | `iat` | 是 | 最多比当前时间晚 60 秒 |
| 载荷 | `exp` | 是 | 未过期，且 `exp − iat ≤ 300` 秒 |
| 载荷 | `iss` | 否 | 宿主自定义 |
| 载荷 | `name` | 否 | 不超过 255 字符 |
| 载荷 | `picture` | 否 | 不超过 500 字符且是 http(s) URL，否则忽略 |
| 载荷 | `jti` | 否 | 不校验 |

- 密钥字节：控制台展示的密钥串**原样按 UTF-8 取字节**，不做 base64 解码。文档与示例都要写明，这是宿主接入最常见的出错点。
- 验签顺序：当前密钥，再到期时刻未过的 prev。
- `sub` 上限 128 保证 `passports.identifier`（`{tenantId}:{sub}`，`varchar(255)`）不会溢出。
- 旧的自定义格式不做兼容，功能未发布。
- 校验结果带原因码：`malformed`、`bad_signature`、`wrong_channel`、`expired`、`not_yet_valid`、`lifetime_too_long`、`invalid_subject`、`mode_anonymous`。

### 4.4 换票与模式判定

- 新增 `EmbedAccessPolicy`（`channel.support`，纯函数）。输入是登录模式、密钥状态、断言状态，输出是「发什么票、是否带 `identityRejected`、是否拒绝」。§3.2 的矩阵用表驱动测试逐格覆盖。
- `exchange` 按 `EmbedAccessPolicy` 的结果行事。匿名路径（请求体为空、渠道为 `anonymous`）的响应逐字节不变。
- `EmbedAuthFilter` 在解析出渠道后执行 §3.2 的会话票规则。`doFilterInternal` 现在约 90 行，已超过 80 行的方法长度线，新判定必须抽成私有方法。
- 新增 `GET /api/v1/embed/{channelId}/viewer`，返回 `{customerId, displayName, avatar}`，匿名时为空串。挂件据此判断当前身份。不往 `/config` 里加键，是为了让现有金片不动。

### 4.5 会话归属

- `OwnershipView` 增加两个字段：`embedVisitorId`、`customerId`。
- `ensureSession` 在句柄签名校验之后增加归属校验，不通过返回 404 `session not found`：
  - 调用方是客户 C：会话的 `customerId` 必须等于 C。
  - 调用方是匿名：会话的 `customerId` 必须为空，且会话的 `embedVisitorId` 等于请求头 `X-Embed-Visitor` 里的值。
  - 没有访客归属的历史会话维持现状，任何匿名调用方可访问。
- 新增 `POST /api/v1/embed/{channelId}/sessions/claim`（`D2`）：
  - 凭据：客户会话票加 `X-Embed-Visitor`。
  - 动作：把本渠道内该访客名下、尚无客户归属的会话写入 `customerId`，并清空 `embedVisitorId`。
  - 幂等，响应 `{claimed: n}`。
  - 改归后，旧匿名票立刻失去这些会话的访问权。
- 改归的凭据只能是访客 id。它是浏览器 localStorage 里的随机 UUID，保护强度与匿名历史今天相同。
- 控制台预览票带 `kind=p`，在 `required` 渠道上按匿名规则放行。
- 前端所有会话级请求都要带 `X-Embed-Visitor`。`getEmbedMessageList` 现在不带，要补；现有金片的测试请求也要补这个头，响应体预期不变。

### 4.6 记忆主体

归属主体与记忆主体必须分开表达，因为会话域的 owner 范围依赖 `EMBED_SESSION` 主体拼 owner id（`SessionOwnerIds.currentSessionOwnerId`）。

- `TenantContext` 新增 `embedCustomerId`，与 `embedVisitorId` 并列：过滤器按会话票绑定写入，`clear()` 一并清理，`ensureSession` 不动它。
- `TenantScopes.TenantScope` 与 `TenantContextSnapshot` 都要带上这个字段，否则虚拟线程里的记忆读写拿不到身份。
- `MemoryScopes.resolve()`：主体是 `EMBED_CHANNEL` 或 `EMBED_SESSION` 且 `embedCustomerId` 非空时，主体 id 取 `customer:{id}`。
- `MemoryWriteGate.allows()`：同样条件下放行。
- 记忆域只依赖 framework，不触碰 `check-customer-memory-isolation.py` 的 M1 / M2。

### 4.7 客户状态

- `CustomerAccountService.ensure` 遇到 `status = disabled` 抛出领域异常，`exchange` 与 `claim` 映射为 403 `customer disabled`。
- `createSession` 也校验一次。
- 已签发的会话票在客户停用后的残余窗口不超过会话票 TTL（30 分钟）。不为它建按客户的票索引。

### 4.8 轮换与审计

- 轮换与吊销改为只更新三列的定向 UPDATE，不再整行读写，避免与并行的表单保存互相覆盖。
- `rotate-sso-secret` 接受可选请求体 `{graceSeconds}`，默认 86400，`0` 表示不保留 prev，上限 604800。
- `revoke-sso-secret-prev` 维持现有语义。
- 新增审计动作（`AuditAction`，`targetType` 为 `embed_channel`）：

| 常量 | details |
|---|---|
| `embed_channel.sso_secret_rotated` | `{graceSeconds, droppedPrevious}` |
| `embed_channel.sso_secret_revoked` | 无 |
| `embed_channel.sso_secret_revealed` | 无 |
| `embed_channel.publish_token_rotated` | 无 |
| `embed_channel.auth_mode_changed` | `{from, to}` |

审计详情里永不出现实密钥。渠道包经 `audit.api.AuditWritePort` 写入。前端 `auditActionRegistry.ts` 与 7 个语言包同步补展示名。

### 4.9 管理面

- `EmbedChannelRow` 去掉 `ssoSecret` 分量。详情、创建、轮换渠道密钥的响应都不再带密钥。
- 新增 `POST /api/v1/embed-channels/{channelId}/reveal-sso-secret`，ADMIN，响应 `{ssoSecret}`，写审计。未配置时 404。
- `authMode` 写入时严格校验，未知值 400 `invalid auth mode`。读取存量行时才用回落。
- `enabled = true` 且登录模式不是 `anonymous` 时必须有密钥，否则 400 `sso secret is required for this login mode`。
- 创建身份模式的渠道时自动生成密钥。
- 修掉 `F16` 列出的矛盾注释与孤儿 record。

### 4.10 限流

- `exchange` 不参与按 IP 的每分钟限流，渠道级的每分钟与每日限流照旧。理由：它是服务端到服务端的调用，已由渠道密钥鉴权，来源 IP 没有区分度。
- 控制台「每分钟请求上限」的说明补一句：换票请求不计入。
- 装载器改成面板第一次打开才取票可以进一步减少换票量，但会让自定义浮标图标在首次打开前不显示。列为可选，不在本方案范围。

### 4.11 嵌入来源校验（`L0` 实测后定）

现状：过滤器比较的是请求自己的 Origin 或 Referer。挂件页面部署在嵌入域名上，它内部的 API 请求带的都是嵌入域名；前端没有任何地方把宿主页面的来源转交过来。

`L0` 先用一个严格白名单的渠道在浏览器里实测。确认后的方向：

- 嵌入页文档按渠道下发 `Content-Security-Policy: frame-ancestors <allowedOrigins>`，由浏览器对着真实的嵌入方校验。实施路径二选一：nginx `auth_request` 从后端取头，或由后端直接返回 `/embed/{channelId}` 的 HTML。
- 过滤器对来源等于本服务自身来源的请求放行，其余来源仍按白名单。
- `L9` 落地前，控制台白名单提示补一句临时说明：跨域嵌入需要同时填入嵌入页面的域名。

### 4.12 装载器与嵌入页

装载器 `frontend/public/ragagent-widget.js` 是纯 JS 发布物，只靠源码扫描测试钉住。改动后要补对应的扫描用例。

- **只递票模式**（`D5`）：`data-iframe` 指向宿主自己的 iframe，装载器不建浮窗，只负责取票、续期、递票。取票逻辑抽成两种模式共用的内部函数。

```html
<iframe id="ragagent-chat" src="https://嵌入域名/embed/{channelId}"
        style="width:100%;height:640px;border:0" allow="clipboard-write"></iframe>
<script src="https://嵌入域名/ragagent-widget.js"
        data-iframe="#ragagent-chat" data-channel="{channelId}"
        data-token-endpoint="/api/embed-token"></script>
```

- 取票请求加 `cache: 'no-store'`。
- 新增宿主 API：`RagAgent.refreshIdentity()`、`RagAgent.logout()`，事件 `loginRequired`、`loginRequested`、`tokenError`。
- 协议消息的来源前缀沿用 `weknora-host` / `weknora-embed`，不改名。

| 方向 | `type` | 用途 |
|---|---|---|
| 宿主 → iframe | `provide_token` | 现有 |
| iframe → 宿主 | `bootstrap_request` | 现有 |
| 宿主 → iframe | `login_required` | 新增：取票端点返回 401 |
| 宿主 → iframe | `token_error` | 新增：取票端点其它失败 |
| 宿主 → iframe | `identity_reset` | 新增：登出或身份变化，先于新的 `provide_token` |
| iframe → 宿主 | `login_requested` | 新增：用户点了「去登录」 |

嵌入页（`frontend/apps/widget`、`packages/chat-kit`）：

- 取到票后调 `GET /viewer`，与上次身份比较。身份变化时清掉本地会话句柄、重置当前会话、重拉历史列表。
- 当前身份是客户且本地有访客 id 时，调一次 `POST /sessions/claim`。当前正在进行的会话被改归后，用客户票继续访问，对话不中断。
- 登录模式为 `required` 且没有客户票时显示登录态界面，按钮发 `login_requested`。
- 用渠道密钥换票收到 403 `customer token required` 时，提示「该渠道要求登录，请改用安全取票接入」。
- `getEmbedMessageList` 补 `X-Embed-Visitor`。
- 身份模式下续期走现有的 `waitForHostToken`，不经过渠道密钥那一条。

### 4.13 控制台

- 标签改为两个独立选择（§3.3）。新增 `buildSecureIframeSnippet`。
- 身份模式下「公开渠道密钥」置灰并提示。
- 后端示例按登录模式生成，Node 与 Go 各一段。必须包含：宿主自己的登录态中间件、未登录分支、`Cache-Control: no-store`、出站超时、异常兜底、JWS 签发。占位路径去掉 `weknora`。
- 建议把片段生成函数从 916 行的 `chat-kit/src/api/embed/index.ts` 拆到 `api/embed/snippets.ts`，便于单测。
- SSO 密钥卡片只对 ADMIN 显示回显、轮换、吊销，回显走新端点。已有有效 prev 时，轮换确认框提示「更早的密钥将立即失效」。新增「轮换并立即吊销」。
- 切到 `required` 时二次确认：在线匿名访客立即被要求登录，公开凭据的片段不再可用。
- 审计动作注册表与 7 个语言包补新条目。

Node 示例的参考形态（`authMiddleware` 是宿主站点已有的登录态中间件）：

```js
const crypto = require('node:crypto')
const { SignJWT } = require('jose')

const CHANNEL_ID = process.env.RAGAGENT_CHANNEL_ID
const PUBLISH_TOKEN = process.env.RAGAGENT_PUBLISH_TOKEN
const SSO_SECRET = new TextEncoder().encode(process.env.RAGAGENT_SSO_SECRET)

async function customerToken(user) {
  return new SignJWT({ name: user.displayName, picture: user.avatarUrl })
    .setProtectedHeader({ alg: 'HS256', typ: 'JWT' })
    .setAudience(CHANNEL_ID)
    .setSubject(user.id)
    .setIssuedAt()
    .setExpirationTime('5m')
    .sign(SSO_SECRET)
}

app.get('/api/embed-token', authMiddleware, async (req, res) => {
  res.set('Cache-Control', 'no-store')
  if (!req.user && AUTH_MODE === 'required') return res.sendStatus(401)
  try {
    const r = await fetch(`${RAGAGENT_BASE}/api/v1/embed/${CHANNEL_ID}/exchange`, {
      method: 'POST',
      headers: {
        Authorization: `Embed ${PUBLISH_TOKEN}`,
        Origin: SITE_ORIGIN, // 须在渠道的域名白名单里
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(req.user ? { customerToken: await customerToken(req.user) } : {}),
      signal: AbortSignal.timeout(5000),
    })
    if (!r.ok) return res.status(502).json({ error: 'mint failed', status: r.status })
    const { sessionToken, expiresIn } = await r.json()
    res.json({ token: sessionToken, expiresIn })
  } catch {
    res.status(502).json({ error: 'mint failed' })
  }
})
```

Go 示例用 `github.com/golang-jwt/jwt/v5`：`jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString([]byte(secret))`。

### 4.14 文档

- `docs/15`：新增「宿主接入指南」，覆盖页面侧与后端侧清单、tokenEndpoint 契约、JWS 签发、同源与 cookie、CSP、登录登出联动、常见错误码。
- `docs/17`：过滤器判定顺序补「登录模式」一步。
- `docs/18`：治理表补登录模式判定；`L9` 落地后补 `frame-ancestors`。
- 演示页增加一个安全模式示例。
- 旧方案回写 `C5d` 状态；HANDOFF §12 记录。
- `route-policy-map.md` 用 `scripts/checks/check-route-policy.py --map` 重新生成，不手改。`domain-index.md` 与 `module-package-map.md` 的文件数随新类更新。

## 5. 契约与路由变更

| 端点 | 变更 | RBAC / API-Key | 金片 |
|---|---|---|---|
| `POST /api/v1/embed/{cid}/exchange` | 按 §3.2 判定；可选键 `identityRejected`；不参与按 IP 限流 | 公开（现有） | 匿名路径不变；新增矩阵金片 |
| `POST /api/v1/embed/{cid}/identify` | **移除**，由 `claim` 与 `viewer` 取代 | 移除公开规则 | 原本没有 |
| `POST /api/v1/embed/{cid}/sessions/claim` | 新增 | `addPublicRule` | 新增 |
| `GET /api/v1/embed/{cid}/viewer` | 新增 | `addPublicRule` | 新增 |
| `GET /api/v1/embed-channels/{cid}` | 去掉 `ssoSecret` | VIEWER | 不变 |
| `POST /api/v1/embed-channels/{cid}/reveal-sso-secret` | 新增 | ADMIN / `channels` | 新增 |
| `POST /api/v1/embed-channels/{cid}/rotate-sso-secret` | 请求体 `{graceSeconds?}`；响应 `{ssoSecret, droppedPrevious}` | ADMIN | 新增 |
| `POST /api/v1/embed-channels/{cid}/revoke-sso-secret-prev` | 语义不变 | ADMIN | 新增 |
| `POST /agents/{id}/embed-channels`、`PUT /embed-channels/{cid}` | `authMode` 严格校验；身份模式需要密钥；创建时自动生成 | ADMIN | 新增 400 用例；现有不变 |

公开面的错误仍是纯字符串信封 `{"error":"…"}`，管理面按现有口径。

## 6. 分批

| 批 | 内容 | 依赖 | 验收 |
|---|---|---|---|
| `L1` ✅ 2026-11-25 | 密钥加密与回显收口：`V10`、`EmbedSecretCodec`、严格模式、定向 UPDATE、空到期失效、`reveal` 端点、审计动作、行视图去掉 `ssoSecret`、修 `F16`（**含并入上一会话的 V9 与轮换/吊销批**；顺带收口上批欠账：customer 域 repository 门面过 A16、注解 SQL 棘轮 282→298 登记、`MemoryExtractionServiceTest` 补主体绑定） | 无 | 持久化 8/8（密文落库、轮换窗口、明文行按损坏、审计断言）· codec 10/10 · token 11/11 · 契约 +3 金片已签字（1342）· OpenAPI 快照重录 · 守卫 54 绿 · 前端 837/837 + type-check 绿 · 全量 `mvn -B clean verify` **BUILD SUCCESS**（app 4332/0/0）· **提交待办** |
| `L0` ✅ 2026-11-25 | 跨域实测（本机 Chrome/IAB，宿主 9090 × 嵌入 5174 双源环境）：白名单只含宿主域名时挂件显示 `origin not allowed`——**嵌入页 API 请求携带的来源是嵌入域名（5174），与 F10 预判一致**；白名单含嵌入域名+宿主域名时一切正常。`R1`（不加 refresh token）按计划默认执行 | 无 | 结论写入 §9；`L9` **确认要做** |
| `L2` ✅ 2026-11-25 | 会话归属与记忆主体（实现偏差：`embedCustomerId` 落成 `EmbedIdentity(visitor, customer)` 单分量随快照传递——参数数量棘轮按稳定键核对个数，8→9 会红，方案 §7 收拢预案启用）：`OwnershipView` +2 字段、`ensureSession` 归属校验（404）、`POST /sessions/claim`、`GET /viewer`、预览票 `kind=p`、`MemoryScopes` / `MemoryWriteGate` 认 embed 身份里的客户、过滤器设完整身份、前端 load 补访客头 | 无 | 客户身份面 6 金片（exchange-customer / viewer×2 / claim×3）已签字（1348）；改归后旧匿名票 404、客户票读同一会话 200（复用既有金片同形）；gate 单测 4/4；现有金片逐字节不变（42 份格式重写已回退）；verify **BUILD SUCCESS**（app 4333/0/0）· 前端 837/837 + type-check 0 错 · 注解 SQL 棘轮 298→299 登记 · `EmbedIdentity` 登记 tenant 词表 |
| `L3` ✅ 2026-11-25 | 标准 JWS：`CustomerIdentityToken`（jjwt 0.12.6，HS256 固定）替换并退役 `SsoCustomerToken`；aud/sub/iat/exp 契约、寿命 ≤300s、iat 超前 ≤60s、name/picture 忽略型字段、8 个原因码；`SecretView` 随迁；宿主参考实现 `sign(secret, channelId, subject, name, ttl)` | `L1` | 表驱动单测 14/14 覆盖 §4.3 每一行；契约 + OpenAPI 绿（金片对令牌格式不敏感，掩码比较通过）；verify **BUILD SUCCESS**（app 4336/0/0） |
| `L4` ✅ 2026-11-25 | 登录模式判定：`EmbedAccessPolicy`（sealed Assertion 三态 + Decision，10 用例表驱动）、exchange 应用矩阵（`identityRejected` 可选键）、过滤器 required 规则（客户/预览票放行；匿名票 403；渠道密钥只通 exchange/config；切模式旧票立即失效）、移除 `identify`（路由+规则）、`authMode` 写入严格校验（缺键=anonymous，未知值 400）、身份模式创建自动生成密钥、启用校验需要密钥、客户停用 403（`CustomerAccountPort.CustomerDisabledException` + isActive）；两个审计动作落 `EmbedAuditWrites` 共用出口；service 再拆一刀（大文件棘轮 700→754→~712） | `L2` `L3` | 矩阵 + 入口规则 14 新金片已签字（1364）；既有金片 7 份语义更新（cid 主渠道转 upgradeable，行视图 authMode/hasSsoSecret 变值）41 份格式回退；OpenAPI 快照重录（identify 删除 + identityRejected）；verify **BUILD SUCCESS**（app 4346/0/0）· 前端 837/837 + type-check 0 错 |
| `L5` ✅ 2026-11-25 | 安全模式可用性：`exchange` 豁免 per-IP 每分钟桶（渠道全局每分钟 + 每日保留）；装载器取票 `cache: 'no-store'`（源码扫描用例钉住）；限流文案 7 语言补换票豁免说明 | 无 | verify **BUILD SUCCESS**（app 4346/0/0）· 前端 838/838 + check-i18n 绿（新增 no-store 扫描用例） |
| `L6` ✅ 2026-11-25（含实测补丁 a4993f5d6） | 装载器与嵌入页（同前）+ **浏览器实测暴露三缺陷已修**：① 登录态覆盖层被错误态遮蔽（gate 提到模板最前并优先于 loadError）；② 覆盖层在 config 未加载时不渲染（提到外层）；③ 只递票模式仍创建浮窗（host-iframe 模式短路浮窗创建，只留取票/递票） | `L2` `L4` | 源码扫描 4 条 + 前端 841/841 + type-check 0 错 + verify 构建通过；**浏览器实测四条全过**（匿名历史/客户票续接同一会话+claim 改归/required 登录态与 login_requested/只递票取票续期） |
| `L7` ✅ 2026-11-25 | 控制台：片段区改「接入形态（浮窗/内嵌）× 凭据方式（公开/安全）」二维选择（`buildSecureIframeSnippet` 新片段；身份模式公开凭据置灰 + 强制安全）；宿主示例全重写（真实登录态闸门 + JWS 签发 + 未登录分支 + no-store + 出站超时 + 异常兜底 + identityRejected 提示，Node/Go 各一段）；SSO 回显/复制仅 ADMIN；轮换确认含 droppedPrevious 警示 + 「轮换并立即作废」按钮（graceSeconds=0）；切 required 二次确认；文案 7 语言 13 键 | `L1` `L4` | 非 ADMIN 无回显入口（模板限 isAdmin）；身份模式公开凭据置灰；示例含签名与未登录分支；前端 841/841 + type-check 0 错 + check-i18n 绿 + scan-i18n-gaps 修路径后跑通；verify **BUILD SUCCESS**（app 4346/0/0）。**缓做**：审计动作展示名（与 customer.* 一并，现状 fallback 原串） |
| `L8` ✅ 2026-11-25 | 文档与回写：`docs/15` 宿主接入指南（凭据三层/页面与后端清单/模式判定/claim 语义）+ 过滤器七步；`docs/17` 换票行补 JWS 与归属校验；`docs/18` 治理表补登录模式；旧方案 `C5d` 回写（identify 移除注明）；HANDOFF §12 回填 | `L1`–`L7` | `check-doc-truth.py` / `check-route-policy.py` / 守卫全量绿（每批已随 verify 跑过） |
| `L9` ✅ 2026-11-25 | 嵌入来源校验：`EmbedFramePolicy`（allowedOrigins → `frame-ancestors` 指令：含 `*` 不下发 / 空清单 `'none'` / 正常 `'self' + 清单`，7 用例）+ 公开端点 `GET /api/v1/embed-frame-policy/{channelId}`（始终 200 + 可空 CSP 头，AuthFilter 1.55 通道让路 + RBAC 公开规则，内部错误降级无头）；nginx 模板 `auth_request` + `auth_request_set` + `add_header`（`/_embed_frame_policy` 子请求，map 提取渠道 id）；dev vite 不下发（开发者环境 fail-open，避免 5173 控制台预览被误拦）；docs/15/17/18 更新 | `L0` ✅ | 纯函数 7/7 · 2 金片签字（1366）· OpenAPI 快照重录 · **端到端实测**：l6upg 下发 `frame-ancestors 'self' http://localhost:9090 http://localhost:5174`、ghost 渠道无头 · verify **BUILD SUCCESS**（app **4353**/0/0）· 前端 841/841 |

- `L9` 与 `L1`–`L8` 没有代码依赖，可以并行。
- `L4` 与 `L6` 必须同一个版本发布。中间状态下控制台已能选 `required`，但服务端不强制。
- 现有未提交的 V9 与轮换改动建议并入 `L1` 一起提交，避免「详情返回明文」这个中间态进入历史。

## 7. 测试与闸门

**验证顺序**（每批相同）：

1. `mvn -B process-test-classes`：编译加全部守卫与格式检查。
2. 局部测试：`mvn -pl app -am test -Dtest=XxxTest`。
3. 契约变更：`EmbedContractTest -Dcontract.refresh=true` 重录金片，再 `python3 scripts/checks/check-contract-sync.py --write` 签字。签字前逐条核对差异。
4. 路由或响应形状有变：`-Dtest=OpenApiExportTest -Dcontract.refresh=true` 重录快照。
5. 前端：`npm test`、`npm run type-check`、`npm run check-i18n`、`npm run scan-i18n-gaps`。
6. 批次收尾：`bash scripts/run-guards.sh`；最终验收跑一次 `mvn -B clean verify`。

**会直接影响拆分方式的闸门**：

| 闸门 | 影响 |
|---|---|
| `check-file-size.py` | `EmbedChannelService` 基线 732 行、现 750 行，已无余量。新逻辑一律放新类 |
| `check-method-length.py` | 超过 80 行的方法不能再变长。`EmbedAuthFilter.doFilterInternal` 的新判定要抽方法 |
| `check-parameter-count.py` | 超过 7 个参数的方法与构造器只许减。`TenantContextSnapshot` 现有 8 个分量，再加一个之前先看该守卫按条数还是按分量数计；必要时把两个 embed 字段收成一个分量 |
| `check-domain-contracts.py` | 渠道到会话的引用只许经 `channel.api.EmbedSessionOps`，`claim` 与 `OwnershipView` 的变化都加在这个端口上 |
| `check-tenant-scope.py` | 跨线程传递身份只能走 `TenantScope`，不写裸的 capture / replay |
| `check-log-level.py` | 断言被拒的日志级别按守卫口径选 |
| `check-contract-sync.py` | 新增金片也要签字 |
| 装载器源码扫描测试 | 纯 JS 发布物没有类型检查与单测构建面，新行为只能靠 `widgetSdkGlobal.test.ts` 这类扫描钉住 |

## 8. 迁移与上线

- **迁移**：`V10`，放宽三列并回填到期时刻。Flyway 配置不需要改。
- **配置**：生产必须设置 `SYSTEM_AES_KEY`（恰好 32 字节）。未设置时密钥明文落库，行为与平台其它加密列一致。
- **存量数据**：功能未发布，生产库没有身份模式的行，也没有存量宿主。
- **开发库的明文行**：升级后若配置了密钥，这些行按损坏处理。轮换一次即可恢复。
- **Redis**：升级时在途的会话票是旧格式，解析器必须兼容。
- **发布**：`L1`–`L7` 齐备后再对外说明 `upgradeable` 与 `required`。
- **回滚**：回退到不认识密文的版本后，已加密的密钥无法使用，需要重新轮换。

## 9. 风险与未决

| 项 | 说明 | 处置 |
|---|---|---|
| `R1` 续期方式 | 本方案不加 refresh token | 待确认。若要加，另立批次，需要吊销与重放检测设计 |
| `F10` 白名单 | 跨域嵌入下的实际表现未实测 | `L0` 先测；结论可能推翻 §4.11 |
| 共用设备 | 访客在公共设备上匿名聊天，下一个人登录后，这些会话被改归到他的账号 | 这是 `D2` 的直接后果。如需缓解，可只改归最近 N 小时内有活动的会话，属于产品决策 |
| 匿名历史的保护强度 | 只取决于访客 id 是否泄露 | 本方案不改变这一点。客户归属的会话从改归那一刻起受强校验 |
| 取票端点成为硬依赖 | 身份模式下宿主取票端点不可用时，挂件取不到票 | 挂件显示可重试的错误态；宿主端点建议自带超时 |
| `SYSTEM_AES_KEY` 轮换 | 平台没有重加密机制 | 这三列继承同一限制，不在本方案范围 |
| 限流豁免 | `exchange` 不限 IP 后，持有渠道密钥的人可以刷换票 | 仍受渠道级每分钟与每日限流约束，每次换票只写一个 Redis 键 |
| 多轮轮换 | 只有一个 prev 位 | 保留现状。改用 JWS `kid` 加密钥集合是后续选项 |

## 10. 明确不做

- refresh token（默认，见 `R1`）。
- iframe 片段与纯 widget 片段下的登录。
- `jti` 防重放：断言不进浏览器。
- 非对称签名（EdDSA）：JWS 头里带 `alg`，将来可以切，格式不用再改。
- 手机号验证码登录、客户自助管理记忆、IM 绑定。
- `SYSTEM_AES_KEY` 轮换工具。
