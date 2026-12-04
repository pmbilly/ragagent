/**
 * agentmanagement 域的对外契约：错误业务码（{@code AgentManagementCode}）与
 * agent config jsonb 的形状语义（{@code AgentConfigJson}——补默认/校验/建议项约束，
 * 会话域按同一套语义读同一份 jsonb）。
 */
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.agentmanagement.api;
