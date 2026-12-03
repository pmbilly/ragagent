package com.ragagent.storage.repository;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.framework.persistence.IgnoreTenant;
import com.ragagent.storage.domain.StoredResource;
import com.ragagent.storage.mapper.ResourceMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * 资源注册表仓储。
 *
 * <p>H2/PG 双跑：列序以迁移 {@code 000069_resource_registry.up.sql} 为准
 * （TestSchema 同源）。GetByID/GetByHandle/GetByTenantLocation/GetByPhysicalPath
 * 都带 {@code state = 'active' AND deleted_at IS NULL}；GetValidGrant 是
 * {@code token_hash = ? AND revoked_at IS NULL AND expires_at > now}。</p>
 */
@Repository
public class ResourceRepository {

    private final ResourceMapper mapper;

    public ResourceRepository(ResourceMapper mapper) {
        this.mapper = mapper;
    }

    /** NotFound → empty（不是错误）。 */
    public Optional<StoredResource> getById(long id) {
        return Optional.ofNullable(mapper.getById(id, StoredResource.STATE_ACTIVE));
    }

    /** NotFound → empty，同 {@link #getById}。 */
    public Optional<StoredResource> getByHandle(String handle) {
        return Optional.ofNullable(mapper.getByHandle(handle, StoredResource.STATE_ACTIVE));
    }

    /**
     * 按物理路径取行。
     *
     * <p>历史/规范的 {@code local://…} 引用不是 resource 手柄，但 {@code /r/{token}}
     * 能力链接仍然要能签出来（IM 发图依赖它），所以签名前需要按路径回查资源行。</p>
     */
    public Optional<StoredResource> getByPhysicalPath(String physicalPath) {
        return Optional.ofNullable(
                mapper.getByPhysicalPath(physicalPath, StoredResource.STATE_ACTIVE));
    }

    /** 按租户 + 位置哈希取行（唯一性由 state='active' 承担）。 */
    public Optional<StoredResource> getByTenantLocation(long tenantId, String locationHash) {
        return Optional.ofNullable(mapper.getByTenantLocation(
                tenantId, locationHash, StoredResource.STATE_ACTIVE));
    }

    /**
     * 注册表行插入。id/时间戳在代码侧显式生成
     * （H2 测试库无列默认；PG 同样接受显式值）。
     */
    public void createResource(StoredResource r) {
        long id = r.getId() == null ? IdWorker.getId() : r.getId();
        String state = r.getState() == null ? StoredResource.STATE_ACTIVE : r.getState();
        mapper.createResource(id, r, state, OffsetDateTime.now());
    }

    /**
     * 绑定插入：重复绑定幂等成功——按"插入失败即视为已绑定"吞掉冲突
     * （PG 的 unique violation 与 H2 的主键冲突文案都归入此分支）。
     */
    public void createBinding(long resourceId, long tenantId, String ownerType,
            long ownerId, String relation) {
        try {
            mapper.createBinding(IdWorker.getId(), resourceId, tenantId, ownerType,
                    ownerId, relation, OffsetDateTime.now());
        } catch (RuntimeException e) {
            if (isUniqueViolation(e)) {
                return;
            }
            throw e;
        }
    }

    /** state=deleted + deleted_at（软删）。 */
    public void markDeleted(long resourceId) {
        mapper.markDeleted(resourceId, StoredResource.STATE_DELETED, OffsetDateTime.now());
    }

    /** 写入 access grant 行；租户归属从 resource 父行复制。 */
    public void createGrant(String tokenHash, long resourceId, String accessScope,
            OffsetDateTime expiresAt, long tenantId) {
        mapper.createGrant(IdWorker.getId(), tokenHash, resourceId, tenantId, accessScope,
                expiresAt, OffsetDateTime.now());
    }

    /** 行存在但 revoked → empty（NotFound 语义）。 */
    @IgnoreTenant(purpose = "capability token 按 hash 定位资源")
    public Optional<Long> getValidGrantResourceId(String tokenHash, OffsetDateTime now) {
        return Optional.ofNullable(mapper.getValidGrantResourceId(tokenHash, now));
    }

    /**
     * 过期行整体删除；<b>被撤销的行保留到过期为止</b>
     * （它是"同窗口派生 token 不能复活访问"的墓碑）。
     */
    public void deleteExpiredGrants(OffsetDateTime before) {
        mapper.deleteExpiredGrants(before);
    }

    /**
     * 资源绑定里的知识文档 id（{@code owner_type='knowledge'}）。
     *
     * <p>知识文档/知识库的存活与归属校验由 knowledge 域的
     * {@code StorageReferenceProvider} 完成，storage 只读自己的绑定表。</p>
     */
    public List<Long> findKnowledgeOwnerIds(long tenantId, long resourceId) {
        return mapper.findBindingOwnerIds(tenantId, resourceId);
    }

    /** 绑定存在性（通用 owner_type/relation；{@code web_page} 等会话绑定检查用）。 */
    public boolean hasBinding(long tenantId, long resourceId, String ownerType,
            long ownerId, String relation) {
        return mapper.countBinding(tenantId, resourceId, ownerType, ownerId, relation) > 0;
    }

    /** 消息 artifact 绑定存在性。 */
    public boolean hasMessageArtifactBinding(long tenantId, long resourceId, long messageId) {
        if (messageId <= 0) {
            return false;
        }
        return hasBinding(tenantId, resourceId, "message", messageId, "artifact");
    }

    private static boolean isUniqueViolation(RuntimeException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
        return msg.contains("unique") || msg.contains("duplicate") || msg.contains("conflict")
                || msg.contains("primary key");
    }
}
