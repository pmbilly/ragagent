# EmbedSessionCatalogPort 拆窄提案（I-2 盘点）

> 日期：2026-11-26
> 状态：**已实施（2026-11-26，拆法 1）**
> 来源：`docs/internal/plans/ops-support-deferred-fixes-2026-11-26.md` 任务 C
> 结论速览：推荐**拆法 1（两端口 3 + 7）**——零端点/金片改动，涉 7 个文件，两侧都进预算且不留新基线。

## 0. 现状

- 契约：`backend/app/src/main/java/com/ragagent/channel/api/EmbedSessionCatalogPort.java`，**10 个方法**，端口预算上限 7。
- 实现：`backend/app/src/main/java/com/ragagent/session/adapter/EmbedSessionCatalogAdapter.java`，单类实现全部 10 个方法（owner 串规则、描述标记、查询口径都在会话域内）。
- 消费者：**仅三个 embed 控制器**——`EmbedInteractionController`（门校验）、`EmbedChannelPublicController`（创建/删除/列表/改归）、`EmbedChannelManagementController`（统计）。`EmbedChannelService` 不引用本端口（全仓 grep 无命中）。
- 守卫：`scripts/baselines/contract-shape.baseline.json` 的 `ports.EmbedSessionCatalogPort` 登记 10 方法 + 理由；脚本按条目放宽、失效只提示不失败。
- 冲突点：终审指出登记与守卫「不能新增条目」条款冲突。事实层面该条目是上一批 `EmbedSessionOps → EmbedSessionCatalogPort` 换名后继承的存量登记（非本批新增），但按批次规则仍应靠拆窄消除，而不是长期挂基线。

## 1. 十个方法逐个盘点

| # | 签名 | 实现（`EmbedSessionCatalogAdapter`） | channel 侧消费点 | 语义 |
|---|---|---|---|---|
| 1 | `OwnershipView ownership(long tenantId, String sessionId)` | `:37` → `SessionService.getSessionById`，异常吞掉返回 `null` | `EmbedInteractionController.ensureSession():289` | **门校验**（每个 embed 委托端点的同步前置，热路径） |
| 2 | `String createVisitorSession(long tenantId, String channelId, String marker, String visitorId)` | `:52` → 建 `Session` + `createSession`，再 `attachOwner` | `EmbedChannelPublicController.createSession():187`（`POST /api/v1/embed/{channelId}/sessions`） | **写路径**（匿名会话创建，每次新对话一次） |
| 3 | `String createCustomerSession(long tenantId, String channelId, String marker, String customerId)` | `:64` → 同上，归属记 `customer_id` | `EmbedChannelPublicController.createSession():189` | **写路径**（登录客户会话创建） |
| 4 | `void attachOwner(long tenantId, String channelId, String sessionId)` | `:76` → `SessionRepository.setOwnerId`，失败静默 | `EmbedInteractionController.ensureSession():299`（仅 `userId` 为空时补 owner） | **门校验的写副作用**（best-effort，热路径） |
| 5 | `long countSessions(long tenantId, String channelId)` | `:86` → `SessionListQuery(source="embed:"+channelId)` + `queryPaged(...).total()` | `EmbedChannelManagementController.stats():303`（`GET /api/v1/embed-channels/{channelId}/stats`） | **读路径**（管理面统计，打开渠道详情一次） |
| 6 | `List<VisitorSessionRow> visitorSessions(long tenantId, String marker, String visitorId, int limit)` | `:93` → `listEmbedVisitorSessions` + 投影映射 | `EmbedChannelPublicController.listSessions():265`（`GET /api/v1/embed/{channelId}/sessions`） | **读路径**（挂件历史列表，每次打开一次） |
| 7 | `List<VisitorSessionRow> customerSessions(long tenantId, String marker, String customerId, int limit)` | `:104` → `listEmbedCustomerSessions` + 投影映射 | `EmbedChannelPublicController.listSessions():268` | **读路径**（同上，登录客户分支） |
| 8 | `boolean deleteVisitorSession(long tenantId, String marker, String visitorId, String sessionId)` | `:115` → 200 条扫描做归属校验，再软删 | `EmbedChannelPublicController.deleteSession():223`（`DELETE /api/v1/embed/{channelId}/sessions/{sessionId}`） | **写路径**（访客删会话） |
| 9 | `boolean deleteCustomerSession(long tenantId, String marker, String customerId, String sessionId)` | `:131` → 同上，客户分支 | `EmbedChannelPublicController.deleteSession():225` | **写路径**（客户删会话） |
| 10 | `int claimVisitorSessions(long tenantId, String marker, String customerId, String visitorId)` | `:151` → `SessionRepository.claimVisitorSessions`（幂等） | `EmbedChannelPublicController.claim():331`（`POST /api/v1/embed/{channelId}/sessions/claim`） | **写路径**（登录改归，登录成功一次） |

观察：门校验两方法（#1/#4）是**每请求**热路径且被 5 个 embed 委托端点共用；其余 8 个是**每用户动作**一次的管理/生命周期操作，其中 #5 只在管理面被消费（与公开面零交集）。

## 2. 拆法

### 拆法 1：两端口——门校验 3 / 生命周期 7（推荐）

- `EmbedSessionGatePort`：`ownership`、`attachOwner`、`countSessions`（3）
- `EmbedSessionLifecyclePort`：`createVisitorSession`、`createCustomerSession`、`deleteVisitorSession`、`deleteCustomerSession`、`visitorSessions`、`customerSessions`、`claimVisitorSessions`（7）
- 边界取自任务书自然边界：**门校验**（含 `countSessions` 这类"按渠道口径看会话"的只读校验/统计）与**会话生命周期**（create / delete / list / claim）。
- 改动面：7 文件 = 2 个新契约 + `EmbedSessionCatalogAdapter` 改 `implements` 两接口（单类不动）+ 3 个控制器改注入/字段名 + 删基线条目。
- 契约风险：**零**。端点集合、路径、响应体、错误码都不变；`EmbedContractTest` 的 92 个 `emb-*` 金片不涉及接口形状，仅覆盖 HTTP 行为。Spring 注入面从 1 个 bean 类型变 2 个（同一实现类同时实现两者，自动装配无需 `@Qualifier`）。
- 守卫达标：**是**（3 ≤ 7 且 7 ≤ 7），基线条目可删。

### 拆法 2：三端口——门 2 / 写 5 / 读+统计 3

- `EmbedSessionGatePort`：`ownership`、`attachOwner`（2）
- `EmbedSessionCommandPort`：`createVisitorSession`、`createCustomerSession`、`deleteVisitorSession`、`deleteCustomerSession`、`claimVisitorSessions`（5）
- `EmbedSessionQueryPort`：`visitorSessions`、`customerSessions`、`countSessions`（3）
- 改动面：8~9 文件 = 3 个新契约 + adapter 改 `implements` 三接口 + 3 个控制器（`EmbedChannelPublicController` 同时注入 command/query 两个端口）+ 删基线条目。
- 契约风险：**零**（同上）；代价是 `EmbedChannelPublicController` 构造器从 5 参变 6 参，注入面变宽。
- 守卫达标：是（2 / 5 / 3）。

### 拆法 3：保持现状 + 基线登记（不拆）

- 改动面：0（现状）；仅把基线 `reason` 补成"终审已裁决维持"。
- 契约风险：零。
- 守卫达标：**否**——条目继续占着超限端口，且与「不新增条目」规则持续冲突；仅在"拆窄收益低于改动噪声"时才值得选，本端口不属此列（消费者只有 3 个控制器，拆分是纯机械改动）。

### 对比

| 维度 | 拆法 1（两端口 3+7） | 拆法 2（三端口 2+5+3） | 拆法 3（维持） |
|---|---|---|---|
| 改动文件数 | 7 | 8~9 | 0 |
| 端口方法数 | 3 / 7 | 2 / 5 / 3 | 10（超限） |
| 端点/金片风险 | 零 | 零 | 零 |
| 控制器构造器变化 | 各 1 个新参（Public 保持 1 个目录端口） | Public 变 2 个会话端口 | 无 |
| 守卫达标 | 是 | 是 | 否 |

## 3. 推荐：拆法 1

理由：

1. 与任务书给定的自然边界逐条对齐（门校验 vs 生命周期），评审时无需再解释新概念（"command/query" 三端口引入 CQRS 词汇，而本仓其他端口未用该切法）。
2. 两个端口都严格进预算（3 / 7），可**直接删除** `contract-shape.baseline.json` 条目，守卫回到"无例外"状态。
3. 消费面稳定：门端口只被 `EmbedInteractionController` 用，生命周期端口只被 `EmbedChannelPublicController` + `EmbedChannelManagementController`（`countSessions`）用——两端口各只有一个或两个注入点，不存在跨控制器共用造成的"半依赖"。
4. 拆法 2 的读/写再切在生产侧收益低：adapter 仍是同一个类、同一份 `SessionRepository` 依赖，仅是把 10 行 `@Override` 分到三个头文件。

## 4. 不实施声明与验收

- 本文件原文**只出提案**：不改任何 Java / 脚本 / 基线；不动端点与金片。
- 验收：文档落盘即可；若拍板拆法 1，实施批次另行开任务书（预计 7 文件 + 删 1 条基线 + `EmbedContractTest`/`EmbedChannelPersistenceTest` 定向回归）。

## 5. 实施记录（2026-11-26，拆法 1 已落地）

- 契约：`EmbedSessionCatalogPort`(10) → `EmbedSessionGatePort`(3) + `EmbedSessionLifecyclePort`(7)；`OwnershipView` 随门端口、`VisitorSessionRow` 随生命周期端口内嵌。
- 实现：`EmbedSessionCatalogAdapter` 同时实现两端口（单类、单份 `SessionService`/`SessionRepository` 依赖，无转发层）。
- 消费方：`EmbedInteractionController` 注入门端口（ownership / attachOwner）；`EmbedChannelManagementController` 注入门端口（countSessions）；`EmbedChannelPublicController` 注入生命周期端口（创建 / 列表 / 删除 / 改归）。
- 守卫：`scripts/baselines/contract-shape.baseline.json` 删除 `EmbedSessionCatalogPort` 条目，端口预算回到 0 例外；`port-map` / `module-package-map` / `domain-index` 已再生（端口 70 → 71）。
- 验证：embed 四定向测试 23 绿；`mvn -B clean verify` 145/333/326/158/4353，守卫 53 绿。
