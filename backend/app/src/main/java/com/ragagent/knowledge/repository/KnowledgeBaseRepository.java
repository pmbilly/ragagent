package com.ragagent.knowledge.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.mapper.KnowledgeBaseMapper;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * knowledge_base 行级读写。
 *
 * <p>契约同 {@link KnowledgeRepository}：只做数据访问，不抛业务异常、不依赖 service，
 * 方向恒为 repository ← service。</p>
 */
@Component
public class KnowledgeBaseRepository {

    private final KnowledgeBaseMapper kbMapper;

    public KnowledgeBaseRepository(KnowledgeBaseMapper kbMapper) {
        this.kbMapper = kbMapper;
    }

    /** 插入新行。 */
    /**
 * 当前租户 + 未软删的全部 KB（**含临时库、不排序**）。
 *
 * <p>租户范围由 TenantLine 注入（生产）+ RLS 兜底；本方法不再手写 tenant_id。
 * 与 {@link #listActive()} 的区别是后者额外排除临时库并按 created_at 倒序。</p>
 */
    public List<KnowledgeBase> listAll() {
        return kbMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .isNull(KnowledgeBase::getDeletedAt));
    }

    /** 按 id 批量取未软删行（推荐问题跨租户分组用；不附加租户谓词，沿用旧 SQL 语义）。 */
    public List<KnowledgeBase> findByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return kbMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .in(KnowledgeBase::getId, ids)
                .isNull(KnowledgeBase::getDeletedAt));
    }

    /** 绑定到指定向量库的未软删 KB 数（vectorstore 引用检查；租户由 TenantLine/RLS 限定）。 */
    public long countByVectorStoreId(long vectorStoreId) {
        return kbMapper.selectCount(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getVectorStoreId, vectorStoreId)
                .isNull(KnowledgeBase::getDeletedAt));
    }

    /** 绑定到指定存储后端的未软删 KB 数（storage 引用检查，逐字保留旧 SQL 的租户谓词）。 */
    public long countByStorageBackendId(long tenantId, long storageBackendId) {
        return kbMapper.selectCount(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getTenantId, tenantId)
                .eq(KnowledgeBase::getStorageBackendId, storageBackendId)
                .isNull(KnowledgeBase::getDeletedAt));
    }

    public void insert(KnowledgeBase kb) {
        kbMapper.insert(kb);
    }

    /** 当前租户 + 未软删按 id 取行（找不到返回 {@code null}）；租户范围由 TenantLine + RLS 承担。 */
    public KnowledgeBase findById(long id) {
        return kbMapper.selectOne(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getId, id)
                .isNull(KnowledgeBase::getDeletedAt)
                .last("LIMIT 1"));
    }

    /** **无租户过滤**（move/copy/duplicate 的 403/404 分歧前提）：未软删按 id 取行。 */
    public KnowledgeBase findByIdOnly(long id) {
        return kbMapper.selectOne(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getId, id)
                .isNull(KnowledgeBase::getDeletedAt)
                .last("LIMIT 1"));
    }

    /**
     * 按 id 取 KB，**不过滤软删**（与 {@code mapper.selectById} 一致；对比 {@link #findByIdOnly(long)}）。
     */
    public KnowledgeBase findByIdAny(long id) {
        return kbMapper.selectById(id);
    }

    /** 当前租户非临时库，created_at DESC（两处列表查询同形，合并为一份）。 */
    public List<KnowledgeBase> listActive() {
        return kbMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::isIsTemporary, false)
                .isNull(KnowledgeBase::getDeletedAt)
                .orderByDesc(KnowledgeBase::getCreatedAt));
    }

    /** 移动目标列表：同 type + 同 embedding_model_id + 非临时 + 排除自身；created_at DESC。 */
    public List<KnowledgeBase> listMoveTargets(String type, Long embeddingModelId, long excludeId) {
        LambdaQueryWrapper<KnowledgeBase> qw = new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getType, type)
                .eq(KnowledgeBase::isIsTemporary, false)
                .ne(KnowledgeBase::getId, excludeId)
                .isNull(KnowledgeBase::getDeletedAt)
                .orderByDesc(KnowledgeBase::getCreatedAt);
        if (embeddingModelId == null) {
            qw.isNull(KnowledgeBase::getEmbeddingModelId);
        } else {
            qw.eq(KnowledgeBase::getEmbeddingModelId, embeddingModelId);
        }
        return kbMapper.selectList(qw);
    }

    /** 按主键整行更新。 */
    public void updateById(KnowledgeBase kb) {
        kbMapper.updateById(kb);
    }

    /** 软删 KB 行（置 deleted_at）。 */
    public void softDelete(long id, OffsetDateTime now) {
        kbMapper.update(null, new LambdaUpdateWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getId, id).set(KnowledgeBase::getDeletedAt, now));
    }
}
