package com.ragagent.mcp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.mcp.domain.McpService;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * MCP 服务仓储。
 *
 * <p>软删每查询显式 {@code deleted_at IS NULL}；共享目录可见性
 * {@code tenant_id = ? OR is_builtin}；5 个 jsonb 列两向 TypeHandler；SQL 在
 * {@code resources/mapper/mcp/McpServiceMapper.xml}。</p>
 */
@Mapper
public interface McpServiceMapper extends BaseMapper<McpService> {

    McpService getByIdForTenant(@Param("tenantId") long tenantId, @Param("id") Long id);

    List<McpService> listForTenant(@Param("tenantId") long tenantId);

    List<McpService> listEnabledForTenant(@Param("tenantId") long tenantId);

    /** ids 为空时由 service 层短路。 */
    List<McpService> listByIdsForTenant(@Param("tenantId") long tenantId, @Param("ids") List<Long> ids);

    /** 部分列更新：未提供字段不动（详见 XML 的 if 条件）。 */
    int updatePartial(McpService service);

    /** 软删除（写 deleted_at），非物理删除。 */
    int softDelete(@Param("tenantId") long tenantId, @Param("id") Long id,
                   @Param("deletedAt") OffsetDateTime deletedAt);
}
