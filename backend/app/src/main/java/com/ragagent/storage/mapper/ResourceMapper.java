package com.ragagent.storage.mapper;

import com.ragagent.storage.domain.StoredResource;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code resources} / {@code resource_bindings} / {@code resource_access_grants} 表 Mapper。
 *
 * <p>SQL 在 {@code resources/mapper/storage/ResourceMapper.xml}。资源读面均带
 * {@code state='active' AND deleted_at IS NULL}（软删与 state 在写入路径同置）。</p>
 */
@Mapper
public interface ResourceMapper {

    StoredResource getById(@Param("id") long id, @Param("state") String state);

    StoredResource getByHandle(@Param("handle") String handle, @Param("state") String state);

    StoredResource getByPhysicalPath(@Param("physicalPath") String physicalPath,
                                     @Param("state") String state);

    StoredResource getByTenantLocation(@Param("tenantId") long tenantId,
                                       @Param("locationHash") String locationHash,
                                       @Param("state") String state);

    int createResource(@Param("id") long id, @Param("r") StoredResource resource,
                       @Param("state") String state, @Param("now") OffsetDateTime now);

    int createBinding(@Param("id") long id, @Param("resourceId") long resourceId,
                      @Param("tenantId") long tenantId, @Param("ownerType") String ownerType,
                      @Param("ownerId") long ownerId, @Param("relation") String relation,
                      @Param("now") OffsetDateTime now);

    int markDeleted(@Param("resourceId") long resourceId, @Param("state") String state,
                    @Param("now") OffsetDateTime now);

    int createGrant(@Param("id") long id, @Param("tokenHash") String tokenHash,
                    @Param("resourceId") long resourceId, @Param("tenantId") long tenantId,
                    @Param("accessScope") String accessScope,
                    @Param("expiresAt") OffsetDateTime expiresAt,
                    @Param("now") OffsetDateTime now);

    Long getValidGrantResourceId(@Param("tokenHash") String tokenHash,
                                 @Param("now") OffsetDateTime now);

    int deleteExpiredGrants(@Param("before") OffsetDateTime before);

    /** 资源绑定里的知识文档 id（owner_type='knowledge'；知识表由 knowledge 端口校验）。 */
    List<Long> findBindingOwnerIds(@Param("tenantId") long tenantId,
                                   @Param("resourceId") long resourceId);

    int countBinding(@Param("tenantId") long tenantId, @Param("resourceId") long resourceId,
                     @Param("ownerType") String ownerType, @Param("ownerId") long ownerId,
                     @Param("relation") String relation);
}
