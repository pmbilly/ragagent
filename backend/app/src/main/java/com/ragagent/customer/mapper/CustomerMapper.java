package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.Customer;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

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

    /** 按主键查有效客户（带租户限定）。 */
    @Select("SELECT id, tenant_id, passport_id, display_name, avatar, status, quota,"
            + " created_at, updated_at, deleted_at"
            + " FROM customers"
            + " WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted_at IS NULL"
            + " LIMIT 1")
    Customer findActiveById(@Param("tenantId") Long tenantId, @Param("id") String id);

    /** 管理面分页：状态为空表示不过滤，最近创建在前。 */
    @Select("<script>SELECT id, tenant_id, passport_id, display_name, avatar, status, quota,"
            + " created_at, updated_at, deleted_at FROM customers"
            + " WHERE tenant_id = #{tenantId} AND deleted_at IS NULL"
            + "<if test='status != null and status != \"\"'> AND status = #{status}</if>"
            + " ORDER BY created_at DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Customer> listPaged(@Param("tenantId") Long tenantId, @Param("status") String status,
                             @Param("limit") int limit, @Param("offset") int offset);

    /** 管理面分页总数。 */
    @Select("<script>SELECT COUNT(1) FROM customers"
            + " WHERE tenant_id = #{tenantId} AND deleted_at IS NULL"
            + "<if test='status != null and status != \"\"'> AND status = #{status}</if></script>")
    long countPaged(@Param("tenantId") Long tenantId, @Param("status") String status);

    /** 启停：只在未软删的行上生效。 */
    @Update("UPDATE customers SET status = #{status}, updated_at = #{now}"
            + " WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted_at IS NULL")
    int updateStatus(@Param("tenantId") Long tenantId, @Param("id") String id,
                     @Param("status") String status, @Param("now") OffsetDateTime now);

    /** 改展示名与配额。 */
    @Update("UPDATE customers SET display_name = #{displayName}, quota = #{quota}, updated_at = #{now}"
            + " WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted_at IS NULL")
    int updateProfile(@Param("tenantId") Long tenantId, @Param("id") String id,
                      @Param("displayName") String displayName, @Param("quota") String quota,
                      @Param("now") OffsetDateTime now);

    /** 软删客户（管理面删除；记忆由记忆域端口另行擦除）。 */
    @Update("UPDATE customers SET deleted_at = #{now}, updated_at = #{now}"
            + " WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted_at IS NULL")
    int softDelete(@Param("tenantId") Long tenantId, @Param("id") String id,
                   @Param("now") OffsetDateTime now);
}
