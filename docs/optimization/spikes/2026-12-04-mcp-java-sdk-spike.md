# MCP Java SDK 2.2.0 Spike（M-0）

> 日期：2026-12-05（方案编制日 2026-12-04）
> 依据：`blueprint-p0-p1-execution-plan-2026-12-04.md` §9.1 / 蓝图 D26
> 方法：Maven Central 工件 + 源码级核对（`mcp-core-2.2.0-sources.jar`）；未做运行时联调。
> 结论：**退回自研客户端**（D26 的“关键项不通过即退回”）。M-3 改为自研缺口小批，不引入 SDK。

## 1. 工件事实

- `io.modelcontextprotocol.sdk:mcp-core:2.2.0` 存在；POM 传递依赖：
  - `reactor-core 3.9.0-RC1`（**RC 版本**）、`jackson-annotations 2.22`、`slf4j-api 2.0.20`、
    `jakarta.servlet-api 6.1.0`。
- 2.x 分两套客户端：
  - **legacy**（`io.modelcontextprotocol.client.*`）：有 `initialize` 握手，`ProtocolVersions` 支持
    2024-11-05 / 2025-03-26 / 2025-06-18 / **2025-11-25**；HTTP 传输为
    `HttpClientStreamableHttpTransport` / `HttpClientSseClientTransport`（JDK `HttpClient`）。
  - **modern**（`io.modelcontextprotocol.modern.*`）：`LATEST_PROTOCOL_VERSION = "2026-07-28"`，
    无握手 stateless 形态——不是本仓要兼容的协议代际。

## 2. 五项验证清单

| # | 关键项 | 证据 | 判定 |
|---|---|---|---|
| 1 | 每跳 SSRF 校验 | 传输只暴露 `clientBuilder(HttpClient.Builder)` / `customizeClient(Consumer<Builder>)`；JDK `HttpClient` 的 redirect 在内部跟随，没有每跳回调/拦截器 | **不通过**（只能 `NEVER` 跟随重定向或放弃逐跳校验） |
| 2 | OAuth 令牌按用户逐请求注入 | `McpAsyncHttpClientRequestCustomizer`（per-request headers） | 通过 |
| 3 | 2025-11-25 协议（initialize 握手） | legacy 客户端 `ProtocolVersions.MCP_2025_11_25` + `LifecycleInitializer` 握手 | 通过（必须用 legacy，不能用 modern） |
| 4 | 取消：`notifications/cancelled` | 源码中**没有** CancelledNotification/发送 API；仅超时/线程中断的本地取消（`McpTimeoutException`、`SyncClientRequester.cancelled`）与资源更新取消注释 | **不通过**（需手写协议帧） |
| 5 | 会话池化/生命周期 | 客户端实例可被 Caffeine 池持有，`close()` 可关连接；池键/过期回调需自建 | 通过（自建池） |

## 3. 结论

按 D26“任一关键项不通过 → 退回自研”：

- **不采纳 SDK 作为传输层**。关键缺口是 #1（逐跳 SSRF）与 #4（cancelled）；#2/#3/#5 可通过配置/自建补，
  但不足以抵消两个硬缺口。
- M-3 改为**自研缺口小批**：在现有 `McpClientManager`/`McpHttp` 上补
  `notifications/cancelled`（M-1）、连接池 Bean 化（若需要）与审计面；不引入 `mcp-core`、
  不新增 Reactor RC / Jackson 2.22 冲突面。
- 版本 2.2.0 已实测存在，但因结论不采纳，**不写入 14.3 新依赖**。

## 4. 复评条件

- SDK 提供 JDK HttpClient 每跳请求钩子（或可插拔 transport filter）且模型化 `notifications/cancelled`；
- 或团队接受“禁重定向 + 手写 cancel 帧”的适配层，并完成运行时联调（届时另立 spike）。