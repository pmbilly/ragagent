/**
 * <b>种类</b>：集成适配
 * <b>入口</b>：MCP 审批与 OAuth 的事件载荷（{@link com.ragagent.mcp.api.ToolApprovalRequiredData} 等）
 * <b>对外契约面</b>：MCP 危险工具审批 / 会话内 OAuth 授权的 SSE 线格式载荷（字段名与 Jackson 注解即前端协议）
 * <b>依赖</b>：framework
 */
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.mcp.api;
