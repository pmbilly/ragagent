package com.ragagent.mcp.mapper;

import com.ragagent.mcp.domain.McpMetadataSummary;
import com.ragagent.mcp.dto.McpMetadata;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * mcp_metadata 仓储语句。
 *
 * <p>复合主键 (tenant_id, service_id, principal)，刻意不继承 BaseMapper。SQL 在
 * {@code resources/mapper/mcp/McpMetadataMapper.xml}；版本护栏与 tools jsonb 两向
 * 映射不变。</p>
 */
@Mapper
public interface McpMetadataMapper {

    McpMetadata getMetadata(@Param("tenant") long tenant,
                            @Param("service") Long service,
                            @Param("principal") String principal);

    List<McpMetadataSummary> listSummariesPostgres(@Param("tenant") long tenant,
                                                   @Param("principals") List<String> principals);

    List<McpMetadataSummary> listSummariesDefault(@Param("tenant") long tenant,
                                                  @Param("principals") List<String> principals);

    int updateIfNotOlder(McpMetadata snapshot);

    int countByKey(@Param("tenant") long tenant,
                   @Param("service") Long service,
                   @Param("principal") String principal);

    int insertSnapshot(McpMetadata snapshot);

    OffsetDateTime selectSyncedAt(@Param("tenant") long tenant,
                                  @Param("service") Long service,
                                  @Param("principal") String principal);
}
