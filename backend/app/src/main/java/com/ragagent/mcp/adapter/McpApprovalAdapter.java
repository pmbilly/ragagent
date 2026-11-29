package com.ragagent.mcp.adapter;

import com.ragagent.agentengine.api.McpApprovalPort;
import com.ragagent.mcp.dto.ResolveToolApprovalRequest;
import com.ragagent.mcp.service.AgentToolApprovalService;
import com.ragagent.mcp.service.McpOAuthFlowService;
import com.ragagent.mcp.service.McpOAuthFlowService.AuthorizeRequest;
import com.ragagent.mcp.service.McpOAuthFlowService.ResolveRequest;
import org.springframework.stereotype.Component;

/**
 * {@link McpApprovalPort} 的 mcp 侧实现：把端口命令映射为 mcp 既有请求 DTO，再调用例层。
 *
 * <p>租户/主体校验、闸门调用、错误映射走用例层；返回值与 HTTP 响应体一致（恒 200 + body）。</p>
 */
@Component
public class McpApprovalAdapter implements McpApprovalPort {

    private final McpOAuthFlowService oauth;
    private final AgentToolApprovalService toolApproval;

    public McpApprovalAdapter(McpOAuthFlowService oauth, AgentToolApprovalService toolApproval) {
        this.oauth = oauth;
        this.toolApproval = toolApproval;
    }

    @Override
    public AuthorizationUrl authorizeUrl(String serviceId, AuthorizeCommand command) {
        AuthorizeRequest req = command == null
                ? null
                : new AuthorizeRequest(command.redirectUri(), command.frontendRedirect());
        return oauth.authorizeUrl(serviceId, req);
    }

    @Override
    public AuthorizationStatus authorizationStatus(String serviceId, String attemptId) {
        return oauth.status(serviceId, attemptId);
    }

    @Override
    public void resolveAuthorization(String pendingId, ResolveCommand command) {
        oauth.resolveMcpOAuth(pendingId, command == null
                ? null
                : new ResolveRequest(command.serviceId(), command.decision()));
    }

    @Override
    public void cancelAuthorization(String pendingId) {
        oauth.cancelMcpOAuth(pendingId);
    }

    @Override
    public void resolveToolApproval(String pendingId, ToolApprovalCommand command) {
        ResolveToolApprovalRequest req = command == null
                ? null
                : new ResolveToolApprovalRequest(
                        command.decision(), command.modifiedArgs(), command.reason());
        toolApproval.resolveToolApproval(pendingId, req);
    }
}
