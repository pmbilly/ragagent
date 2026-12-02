package com.ragagent.mcp.service;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.domain.McpService;
import com.ragagent.mcp.domain.McpToolApproval;
import com.ragagent.mcp.domain.McpToolPolicyPatch;
import com.ragagent.mcp.repository.McpServiceRepository;
import com.ragagent.mcp.repository.McpToolApprovalRepository;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 逐工具审批/启用策略的业务层。
 *
 * <p>三条不能被"优化"掉的语义：</p>
 * <ol>
 *   <li>策略操作前先确认服务可见（否则越权者可给任意 service_id 写策略行）；</li>
 *   <li>空补丁必须拒绝（两个字段都为 null 时没有可写内容）；</li>
 *   <li>{@code SetEnabled} 必须保留 approval、{@code SetRequireApproval} 必须保留 disabled
 *       ——补丁在仓储层是**部分列**更新，别在这里展开成全列写。</li>
 * </ol>
 */
@Service
public class McpToolApprovalService {

    private final McpToolApprovalRepository repo;
    private final McpServiceRepository mcpServiceRepo;

    public McpToolApprovalService(McpToolApprovalRepository repo, McpServiceRepository mcpServiceRepo) {
        this.repo = repo;
        this.mcpServiceRepo = mcpServiceRepo;
    }

    /** 先校验服务可见，再列策略（可为空列表） */
    public List<McpToolApproval> listByService(long tenantId, String serviceId) {
        Long numericId = requireService(tenantId, serviceId);
        return repo.listByService(tenantId, numericId);
    }

    /** 工具名必填、补丁非空、服务存在 */
    public void setPolicy(long tenantId, String serviceId, String toolName,
                          Boolean requireApproval, Boolean enabled) {
        if (toolName == null || toolName.isEmpty()) {
            throw BizException.of(McpCode.TOOL_NAME_REQUIRED, 400);
        }
        if (requireApproval == null && enabled == null) {
            throw BizException.of(McpCode.TOOL_POLICY_FIELD_REQUIRED, 400);
        }
        Long numericId = requireService(tenantId, serviceId);
        repo.upsertPolicy(tenantId, numericId, toolName,
                new McpToolPolicyPatch(requireApproval, enabled));
    }

    /** 只动 require_approval，enabled 保持不变 */
    public void setRequireApproval(long tenantId, String serviceId, String toolName, boolean require) {
        setPolicy(tenantId, serviceId, toolName, require, null);
    }

    /** 只动 enabled，require_approval 保持不变 */
    public void setEnabled(long tenantId, String serviceId, String toolName, boolean enabled) {
        setPolicy(tenantId, serviceId, toolName, null, enabled);
    }

    /** 缺行 → false */
    public boolean isRequired(long tenantId, String serviceId, String toolName) {
        Long numericId = optionalId(serviceId);
        return numericId != null && repo.isRequired(tenantId, numericId, toolName);
    }

    /** <b>缺行 → true</b> */
    public boolean isEnabled(long tenantId, String serviceId, String toolName) {
        Long numericId = optionalId(serviceId);
        return numericId == null || repo.isEnabled(tenantId, numericId, toolName);
    }

    private Long requireService(long tenantId, String serviceId) {
        Long numericId = optionalId(serviceId);
        McpService svc = numericId == null ? null
                : mcpServiceRepo.getByIdForTenant(tenantId, numericId);
        if (svc == null) {
            throw BizException.of(McpCode.TOOL_POLICY_SERVICE_NOT_FOUND, 404);
        }
        return numericId;
    }

    /** 外部服务 ID → bigint；空/非法返回 null（查询按缺行处理）。 */
    private static Long optionalId(String serviceId) {
        if (serviceId == null || serviceId.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(serviceId, "serviceId");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
