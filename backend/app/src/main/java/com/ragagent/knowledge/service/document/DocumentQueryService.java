package com.ragagent.knowledge.service.document;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.projection.KnowledgeProjectionAdapter;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.access.KnowledgeReadPort;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.KnowledgeAccessService;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import com.ragagent.retrieval.api.KnowledgeDocumentFacts;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * 文档查询主路径：分页列表、单条/批量读取与检索侧可达文档装配。
 *
 * <p>分页、排序、权限与批量读取语义保持原实现；批量路径不逐条查询。</p>
 */
@Service
public class DocumentQueryService implements KnowledgeReadPort {

    private final KnowledgeAccessService access;
    private final KnowledgeRepository knowledgeRepository;

    public DocumentQueryService(KnowledgeAccessService access,
                                KnowledgeRepository knowledgeRepository) {
        this.access = access;
        this.knowledgeRepository = knowledgeRepository;
    }

    // ── 查询 ────────────────────────────────────────────────────────────

    /** 真分页（page 默认 1，page_size 默认 20 上限 1000）。 */
    public PageResult<Knowledge> listKnowledge(long kbId, long page, long pageSize,
                                               String keyword, String parseStatus, String fileType,
                                               String folderPath, boolean folderPresent) {
        access.requireKb(kbId);
        return knowledgeRepository.searchPage(
                kbId, page, pageSize, keyword, parseStatus, fileType, folderPath, folderPresent);
    }

    @Override
    public Knowledge getKnowledge(long id) {
        return access.getKnowledge(id);
    }

    /** 仅按 id 取 Knowledge（不做归属校验的原始读）。 */
    @Override
    public Knowledge getKnowledgeByIdOnly(long id) {
        return knowledgeRepository.findByIdOnly(id);
    }

    /** 调用者空间内的可空读取。 */
    public Knowledge getKnowledgeInTenant(long tenantId, long id) {
        return access.getKnowledgeInTenant(tenantId, id);
    }

    /** 按 (tenant, ids) 批量取，<b>不回填 tags</b>。 */
    @Override
    public List<Knowledge> getKnowledgeBatch(long tenantId, List<Long> ids) {
        return access.getKnowledgeBatch(tenantId, ids);
    }

    /** 共享访问口径：当前与 {@link #getKnowledgeBatch} 同实现（端口语义保留）。 */
    public List<Knowledge> getKnowledgeBatchWithSharedAccess(long tenantId, List<Long> ids) {
        return access.getKnowledgeBatchWithSharedAccess(tenantId, ids);
    }

    @Override
    public KnowledgeBase findKb(long kbId) {
        return access.findKb(kbId);
    }

    /**
     * 跨域只读端口的实现（{@link com.ragagent.retrieval.spi.KnowledgeSearchSource}）：检索结果装配按 id
     * 批量取文档元数据，语义与 {@link #getKnowledgeBatchWithSharedAccess} 一致。
     */
    public List<KnowledgeDocumentFacts> findAccessibleDocuments(long tenantId, List<String> knowledgeIds) {
        List<Long> ids = knowledgeIds == null ? List.of() : knowledgeIds.stream()
                .map(raw -> IdCodec.optional(raw, "knowledge_id"))
                .filter(Objects::nonNull)
                .toList();
        List<KnowledgeDocumentFacts> out = new ArrayList<>();
        for (Knowledge k : getKnowledgeBatchWithSharedAccess(tenantId, ids)) {
            out.add(KnowledgeProjectionAdapter.factsOf(KnowledgeRowViews.rowView(k)));
        }
        return out;
    }
}
