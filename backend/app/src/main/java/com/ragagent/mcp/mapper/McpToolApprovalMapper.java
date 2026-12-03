package com.ragagent.mcp.mapper;

import com.ragagent.mcp.domain.McpToolApproval;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * mcp_tool_approvals 仓储语句。
 *
 * <p>缺行语义：enabled=true、require_approval=false；updatePolicy 只写 patch 出现过的列。
 * SQL 在 {@code resources/mapper/mcp/McpToolApprovalMapper.xml}。</p>
 */
@Mapper
public interface McpToolApprovalMapper {

    List<McpToolApproval> listByService(@Param("tenantId") long tenantId,
                                        @Param("serviceId") Long serviceId);

    /** 缺行 → null（调用方判 false）。 */
    Boolean selectRequireApproval(@Param("tenantId") long tenantId,
                                  @Param("serviceId") Long serviceId,
                                  @Param("toolName") String toolName);

    /** 缺行 → null（调用方判 true）。 */
    Boolean selectEnabled(@Param("tenantId") long tenantId,
                          @Param("serviceId") Long serviceId,
                          @Param("toolName") String toolName);

    int updatePolicy(@Param("tenantId") long tenantId,
                     @Param("serviceId") Long serviceId,
                     @Param("toolName") String toolName,
                     @Param("requireApproval") Boolean requireApproval,
                     @Param("enabled") Boolean enabled,
                     @Param("updatedAt") OffsetDateTime updatedAt);

    /** 首次插入：显式传值（enabled 缺省 true）。 */
    int insertPolicy(@Param("id") Long id,
                     @Param("tenantId") long tenantId,
                     @Param("serviceId") Long serviceId,
                     @Param("toolName") String toolName,
                     @Param("requireApproval") boolean requireApproval,
                     @Param("enabled") boolean enabled,
                     @Param("createdAt") OffsetDateTime createdAt,
                     @Param("updatedAt") OffsetDateTime updatedAt);
}
