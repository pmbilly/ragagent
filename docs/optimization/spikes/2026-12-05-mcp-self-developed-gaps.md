# MCP 自研客户端缺口登记（M-3，D26 退回后）

> 日期：2026-12-05
> 依据：`blueprint-p0-p1-execution-plan-2026-12-04.md` §9.4；M-0 spike 结论（SDK 不采纳）。

## 1. 已完成

- **用户停止通知**：`DefaultMcpClient.callTool` 在取消时向服务端发 `notifications/cancelled`
  （requestId 与原请求一致、reason=user cancelled）；`McpClientProtocolTest` 20/20。
- 连接管理仍是现有 `McpClientManager` 的单例/按服务会话形态，未引入额外池化层；
  传输生命周期与 SSRF 校验保持现状。

## 2. 逐项缺口登记（本批不做）

| 项 | 现状 | 决定 | 重评条件 |
|---|---|---|---|
| `notifications/list_changed` | 客户端/UI 按需 `tools/list`，无推送订阅；服务端变更不主动通知 | **登记不做**：当前页面刷新模型不依赖推送 | 工具目录需要实时同步/长会话 UI |
| 进度通知（`notifications/progress`） | 协议未建模；工具调用无逐段进度消费方 | **登记不做**：现有 SSE 已有阶段事件，MCP 工具进度无 UI 落点 | 出现长时 MCP 工具的进度 UI |
| 结构化输出（tool result `structuredContent`） | `DefaultMcpClient.callTool` 只保留 text/image 内容项（既有契约测试钉住） | **登记不做**：扩展会改外部工具载荷契约，需单独立项 | 上游 MCP 服务普遍返回结构化输出且产品需要 |

## 3. 影响

- P1-3 以自研客户端收口：M-1（cancelled）、M-2（fail-close）、M-3（本登记）、M-4（Nimbus 不适用）。
- 不引入 `mcp-core` / Reactor RC / Jackson 2.22 传递依赖。