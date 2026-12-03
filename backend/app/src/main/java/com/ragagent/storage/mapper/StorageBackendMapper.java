package com.ragagent.storage.mapper;

import com.ragagent.storage.domain.StorageBackend;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * storage_backends 表 Mapper。
 *
 * <p>SQL 在 {@code resources/mapper/storage/StorageBackendMapper.xml}：显式列 +
 * resultMap；{@code config} jsonb 读走在 storage 的 JsonNode TypeHandler、写走
 * {@code JsonbRawStringTypeHandler}（服务已序列化/加密的文本）。</p>
 */
@Mapper
public interface StorageBackendMapper {

    StorageBackend getById(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 不过滤 deleted_at（刻意保留：legacy alias 读取含已软删行）。 */
    StorageBackend findLegacyAlias(@Param("tenantId") long tenantId,
                                   @Param("provider") String provider);

    StorageBackend findActiveLegacyAlias(@Param("tenantId") long tenantId,
                                         @Param("provider") String provider);

    List<StorageBackend> list(@Param("tenantId") long tenantId);

    int create(@Param("b") StorageBackend backend, @Param("configJson") String configJson);

    int update(@Param("tenantId") long tenantId, @Param("id") Long id,
               @Param("name") String name, @Param("configJson") String configJson,
               @Param("status") String status, @Param("now") OffsetDateTime now);

    int delete(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 仍指向该后端的活跃资源数（resources 归 storage 属主）。 */
    int countActiveResources(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 同租户未软删重名计数（service 折 409）。 */
    int nameExists(@Param("tenantId") long tenantId, @Param("name") String name);
}
