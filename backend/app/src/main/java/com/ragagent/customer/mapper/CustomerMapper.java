package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.Customer;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 租户内客户档案仓储。
 *
 * <h2>租户限定</h2>
 * <p>SQL 不手写 {@code tenant_id}：TenantLine 注入 + RLS 兜底。
 * 方法参数保留 tenantId 供调用方审计/日志；软删行靠 SQL 显式 {@code deleted_at IS NULL} 过滤。</p>
 *
 * <p>SQL 在 {@code resources/mapper/customer/CustomerMapper.xml}。</p>
 */
@Mapper
public interface CustomerMapper extends BaseMapper<Customer> {

    /** 按 (租户, 身份) 查有效客户档案；不存在返回 {@code null}。 */
    Customer findActive(@Param("tenantId") Long tenantId, @Param("passportId") Long passportId);

    /** 跨租户列举某个 passport 名下的有效客户（平台级注销用；系统通道调用）。 */
    List<Customer> listActiveByPassport(@Param("passportId") Long passportId);

    /** 按主键查有效客户（租户由 TenantLine/RLS 限定）。 */
    Customer findActiveById(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 管理面分页：状态为空表示不过滤，最近创建在前。 */
    List<Customer> listPaged(@Param("tenantId") Long tenantId, @Param("status") String status,
                             @Param("limit") int limit, @Param("offset") int offset);

    /** 管理面分页总数。 */
    long countPaged(@Param("tenantId") Long tenantId, @Param("status") String status);

    /** 启停：只在未软删的行上生效。 */
    int updateStatus(@Param("tenantId") Long tenantId, @Param("id") Long id,
                     @Param("status") String status, @Param("now") OffsetDateTime now);

    /** 改展示名。 */
    int updateProfile(@Param("tenantId") Long tenantId, @Param("id") Long id,
                      @Param("displayName") String displayName, @Param("now") OffsetDateTime now);

    /** 软删客户（管理面删除；记忆由记忆域端口另行擦除）。 */
    int softDelete(@Param("tenantId") Long tenantId, @Param("id") Long id,
                   @Param("now") OffsetDateTime now);
}
