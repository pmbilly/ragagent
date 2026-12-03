package com.ragagent.mcp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.mcp.domain.McpOAuthClient;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * mcp_oauth_clients 仓储。
 *
 * <p>唯一键 (tenant_id, service_id)：调用方 UPDATE 命中即更新、未命中再 INSERT。
 * SQL 在 {@code resources/mapper/mcp/McpOAuthClientMapper.xml}；client_secret 加密列
 * 两向 TypeHandler。</p>
 */
@Mapper
public interface McpOAuthClientMapper extends BaseMapper<McpOAuthClient> {

    McpOAuthClient find(@Param("tenantId") long tenantId, @Param("serviceId") Long serviceId);

    /** 更新列恰为 client_id / client_secret / redirect_uri / updated_at（不含 created_at）。 */
    int updateExisting(McpOAuthClient client);

    int deleteForService(@Param("tenantId") long tenantId, @Param("serviceId") Long serviceId);
}
