package com.ragagent.favorite.mapper;

import com.ragagent.favorite.domain.UserResourceFavorite;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

/**
 * 收藏仓储。
 *
 * <h2>为什么用纯 SQL 而不是 BaseMapper</h2>
 * <p>表是<b>复合主键</b> {@code (user_id, tenant_id, resource_type, resource_id)}，
 * MyBatis-Plus 的 {@code @TableId} 只支持单列；四条查询全部显式写 SQL。
 * 无 jsonb 列，无需方法级 resultMap（自动映射走 map-underscore-to-camel-case）。</p>
 *
 * <p>SQL 在 {@code resources/mapper/favorite/UserResourceFavoriteMapper.xml}：
 * Task 1 的注解 SQL 迁 XML 试点。</p>
 */
@Mapper
public interface UserResourceFavoriteMapper {

    /** 按 (user, tenant, type) 过滤，created_at DESC（新建在前）。 */
    List<UserResourceFavorite> list(String userId, Long tenantId, String resourceType);

    /** 先查段：四键全等查存在性（与 insert 组成先查后插的幂等写入）。 */
    UserResourceFavorite find(String userId, Long tenantId, String resourceType, Long resourceId);

    /** 后插段：created_at 由应用侧传 now。 */
    int insert(UserResourceFavorite favorite);

    /** 返回受影响行数（0 = 幽灵删除，调用方仍按成功处理）。 */
    int delete(String userId, Long tenantId, String resourceType, Long resourceId);
}
