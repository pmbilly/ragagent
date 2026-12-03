package com.ragagent.mcp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.mcp.domain.McpOAuthToken;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * mcp_oauth_tokens 仓储语句。
 *
 * <p>principal 隔离；refresh 租约 CAS 以受影响行数判定（不能用读-改-写）。
 * SQL 在 {@code resources/mapper/mcp/McpOAuthTokenMapper.xml}；token 加密列两向
 * TypeHandler。</p>
 */
@Mapper
public interface McpOAuthTokenMapper extends BaseMapper<McpOAuthToken> {

    McpOAuthToken findForPrincipal(@Param("tenantId") long tenantId,
                                   @Param("principalType") String principalType,
                                   @Param("principalId") String principalId,
                                   @Param("serviceId") Long serviceId);

    /** 更新 token 列（租约列不在更新集里）。 */
    int updateExisting(McpOAuthToken token);

    int deleteForPrincipal(@Param("tenantId") long tenantId,
                           @Param("principalType") String principalType,
                           @Param("principalId") String principalId,
                           @Param("serviceId") Long serviceId);

    /** CAS 抢占：受影响行数 == 1 判成功。 */
    int tryAcquireLease(@Param("tenantId") long tenantId,
                        @Param("principalType") String principalType,
                        @Param("principalId") String principalId,
                        @Param("serviceId") Long serviceId,
                        @Param("leaseId") String leaseId,
                        @Param("leaseUntil") OffsetDateTime leaseUntil,
                        @Param("now") OffsetDateTime now);

    /** 只有仍持有 leaseId 的调用者能释放。 */
    int releaseLease(@Param("tenantId") long tenantId,
                     @Param("principalType") String principalType,
                     @Param("principalId") String principalId,
                     @Param("serviceId") Long serviceId,
                     @Param("leaseId") String leaseId);
}
