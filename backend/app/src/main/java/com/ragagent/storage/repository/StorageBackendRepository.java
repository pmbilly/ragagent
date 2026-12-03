package com.ragagent.storage.repository;

import com.ragagent.storage.domain.StorageBackend;
import com.ragagent.storage.mapper.StorageBackendMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * storage_backends 行仓储。
 *
 * <p>行载体 {@link StorageBackend}；查询/写入语义：
 * List 是 created_at **DESC**；Update 只写 name/config/status/updated_at；
 * 删除是软删（deleted_at = NOW()）。config jsonb 由 service 序列化（含密钥加密）后写字符串
 * ——读 resultMap 挂 JsonNode TypeHandler、写参数挂 {@code JsonbRawStringTypeHandler}，
 * H2/PG 两库同一路径。</p>
 */
@Repository
public class StorageBackendRepository {

    private final StorageBackendMapper mapper;

    public StorageBackendRepository(StorageBackendMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 ID 查：不存在返回 empty（不算错误） */
    public Optional<StorageBackend> getById(long tenantId, Long id) {
        return Optional.ofNullable(mapper.getById(tenantId, id));
    }

    /**
     * provider 的 legacy 别名行（<b>不过滤 deleted_at</b>——刻意保留，别"顺手修好"）；
     * 按主键序取第一条。
     */
    public StorageBackend findLegacyAlias(long tenantId, String provider) {
        return mapper.findLegacyAlias(tenantId, provider);
    }

    /**
     * provider 的 legacy 别名行，**过滤未软删**、按 {@code LIMIT 1} 取（自知识域仓储
     * {@code KnowledgeStorageBackendRepository#findLegacyAliasByProvider} 原样搬入，
     * 供契约端口 {@code StorageBackendPort#findActiveLegacyAliasByProvider} 使用）。
     *
     * <p>⚠️ 与上方 {@link #findLegacyAlias} 刻意不同：那个不过滤 {@code deleted_at}。</p>
     */
    public StorageBackend findActiveLegacyAlias(long tenantId, String provider) {
        return mapper.findActiveLegacyAlias(tenantId, provider);
    }

    /** 列表：按 created_at 倒序 */
    public List<StorageBackend> list(long tenantId) {
        return mapper.list(tenantId);
    }

    /** 全列插入；created_at/updated_at 由 service 显式赋值 */
    public void create(StorageBackend b, String configJson) {
        mapper.create(b, configJson);
    }

    /** 更新：仅更新 name/config/status/updated_at 四列 */
    public void update(long tenantId, Long id, String name, String configJson,
            String status, OffsetDateTime now) {
        mapper.update(tenantId, id, name, configJson, status, now);
    }

    /** 删除：软删（置 deleted_at） */
    public void delete(long tenantId, Long id) {
        mapper.delete(tenantId, id);
    }

    public int countActiveResources(long tenantId, Long id) {
        return mapper.countActiveResources(tenantId, id);
    }

    /** 名称唯一性预检（只看未删行；命中时 service 折 409）。 */
    public boolean nameExists(long tenantId, String name) {
        return mapper.nameExists(tenantId, name) > 0;
    }
}
