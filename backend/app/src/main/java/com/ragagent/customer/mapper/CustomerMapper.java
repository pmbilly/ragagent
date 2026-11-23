package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.Customer;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 租户内客户档案仓储。
 *
 * <h2>租户限定</h2>
 * <p>每条查询都显式带 {@code tenant_id = #{tenantId}}：客户数据按租户隔离，
 * 跨租户读取没有入口。软删行同样靠 SQL 显式过滤。</p>
 */
@Mapper
public interface CustomerMapper extends BaseMapper<Customer> {

    /** 按 (租户, 身份) 查有效客户档案；不存在返回 {@code null}。 */
    @Select("SELECT id, tenant_id, passport_id, display_name, avatar, status, quota,"
            + " created_at, updated_at, deleted_at"
            + " FROM customers"
            + " WHERE tenant_id = #{tenantId} AND passport_id = #{passportId} AND deleted_at IS NULL"
            + " LIMIT 1")
    Customer findActive(@Param("tenantId") Long tenantId, @Param("passportId") String passportId);
}
