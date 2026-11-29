package com.ragagent.knowledge.repository;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.DatabaseDialects;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.domain.KnowledgeTagReferenceCount;
import com.ragagent.knowledge.mapper.KnowledgeTagMapper;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * knowledge_tags 的写入侧仓储，读路径在 {@link KnowledgeTagMapper}。
 * PG/MySQL 由 DB 序列供给，SQLite 走 BeforeCreate 的 {@code MAX(seq_id)+1}。
 * Java 侧 PG 用 {@code NEXTVAL}（insertTagPg）、H2 测试库用 max+1（构造期问一次
 * DatabaseProductName，与 {@link ChunkRepository} 的方言探测同款）。
 * <b>H2 分支保留原因</b>：契约测试（w5a-tag-* 金片）跑 H2，库内无 PG 序列可 NEXTVAL；
 * 全量契约迁真实 PostgreSQL 后方可摘除。</p>
 */
@Component
public class KnowledgeTagRepository {

    private final KnowledgeTagMapper tagMapper;
    private final boolean postgres;

    public KnowledgeTagRepository(KnowledgeTagMapper tagMapper, DataSource dataSource) {
        this.tagMapper = tagMapper;
        this.postgres = DatabaseDialects.isPostgres(dataSource);
    }

    /**
     * "未分类" sort_order=-1 的决策在 service 层；这里只负责 uuid、now、seq_id 分配。
     * {@code autoIncrement} 的列在 PG 上走 RETURNING 回填——CreateTag 的 HTTP
     * 响应 {@code seq_id} 是**真值**（w5a-tag-create 契约样例锁定），不是 0。
     */
    public KnowledgeTag createTag(long tenantId, String kbId, String name, String color, int sortOrder) {
        KnowledgeTag tag = new KnowledgeTag();
        tag.setId(UUID.randomUUID().toString());
        tag.setTenantId(tenantId);
        tag.setKnowledgeBaseId(kbId);
        tag.setName(name);
        tag.setColor(color);
        tag.setSortOrder(sortOrder);
        OffsetDateTime now = OffsetDateTime.now();
        tag.setCreatedAt(now);
        tag.setUpdatedAt(now);
        if (postgres) {
            tagMapper.insertTagPg(tag);
            tag.setSeqId(tagMapper.selectSeqIdById(tag.getId()));
        } else {
            tag.setSeqId(tagMapper.maxSeqId() + 1);
            tagMapper.insertTag(tag);
        }
        return tag;
    }

    // ── KB 标签 CRUD 的读/改/删 ────────────────

    public KnowledgeTag getById(long tenantId, String id) {
        return tagMapper.selectByTenantAndId(tenantId, id);
    }

    public KnowledgeTag getBySeqId(long tenantId, long seqId) {
        return tagMapper.selectByTenantAndSeqId(tenantId, seqId);
    }

    public KnowledgeTag getByName(long tenantId, String kbId, String name) {
        return tagMapper.selectByTenantKbAndName(tenantId, kbId, name);
    }

    public void update(KnowledgeTag tag) {
        tagMapper.updateTag(tag);
    }

    public void delete(long tenantId, String id) {
        tagMapper.deleteByTenantAndId(tenantId, id);
    }

    /**
     * （knowledge / repository/knowledge）：
     * 携带任一指定标签的文档 id（DISTINCT）。标签删除时用它列出待清理的文档。
     */
    /** 单条 knowledge 的标签行（由 service 直连 tagMapper 归位）。 */
    public List<KnowledgeTag> listTagsWithKnowledgeId(String knowledgeId) {
        return tagMapper.selectTagsWithKnowledgeId(List.of(knowledgeId));
    }

    /** 按 id 集合 + 租户取标签。 */
    public List<KnowledgeTag> listTagsByIds(long tenantId, List<String> ids) {
        return tagMapper.selectByTenantAndIds(tenantId, ids);
    }

    /** 清理该 KB 下未引用的标签，返回删除行数（由 service 直连归位）。 */
    public int deleteUnusedTags(long tenantId, String kbId) {
        return tagMapper.deleteUnusedTags(tenantId, kbId);
    }

    /**
 * KB 内标签分页（limit/offset 原样透传；分页归一与关键词过滤见 {@link #listByKb}）。
 *
 * <p> 由 service 直连 {@code tagMapper.listByKB} 归位。</p>
 */
    public List<KnowledgeTag> listTagsByKbPage(long tenantId, String kbId, int limit, int offset) {
        return tagMapper.listByKB(tenantId, kbId, limit, offset);
    }

    /** 按 seqId 集合取标签（由 service 直连归位）。 */
    public List<KnowledgeTag> listTagsBySeqIds(long tenantId, List<Long> seqIds) {
        return tagMapper.selectByTenantAndSeqIds(tenantId, seqIds);
    }

    /** 删除该 knowledge 的标签关系。 */
    public void deleteRelations(String knowledgeId) {
        tagMapper.deleteRelations(knowledgeId);
    }

    /** 建立标签关系（租户归属由调用方从 knowledge/tag 父行传入）。 */
    public void insertRelation(String knowledgeId, String tagId, long tenantId) {
        tagMapper.insertRelation(knowledgeId, tagId, tenantId);
    }

    public List<String> listKnowledgeIdsByTagIds(long tenantId, String kbId, List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return List.of();
        }
        return tagMapper.selectKnowledgeIdsByTagIds(tenantId, kbId, tagIds);
    }

    /** 标签分页结果（仓储内使用）。 */

    /**
     * Pagination.GetPage/GetPageSize 归一（page&lt;1→1、size&lt;1→20、&gt;1000→1000）。
     */
    public PageResult<KnowledgeTag> listByKb(long tenantId, String kbId, Integer page, Integer pageSize, String keyword) {
        int pageNo = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 1000);
        String escaped = keyword == null ? "" : keyword
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        long total = tagMapper.countByKB(tenantId, kbId, escaped);
        int offset = (pageNo - 1) * size;
        List<KnowledgeTag> items = escaped.isEmpty()
                ? tagMapper.listByKB(tenantId, kbId, size, offset)
                : tagMapper.listByKBKeyword(tenantId, kbId, escaped, size, offset);
        return PageResult.of(items, total, pageNo, size);
    }

    /** 单个标签的引用计数（知识 + Chunk），聚合为具名值对象。 */
    public KnowledgeTagReferenceCount countReferences(long tenantId, String kbId, String tagId) {
        return new KnowledgeTagReferenceCount(
                tagMapper.countKnowledgeRefs(tenantId, kbId, tagId),
                tagMapper.countChunkRefs(tenantId, kbId, tagId));
    }

    /** 批量引用计数：入参每个 id 都有键（无引用 → 零值），缺失/跨租户 id 自然无计数。 */
    public Map<String, KnowledgeTagReferenceCount> batchCountReferences(long tenantId, String kbId,
                                                                        List<String> tagIds) {
        Map<String, KnowledgeTagReferenceCount> result = new HashMap<>();
        for (String id : tagIds) {
            result.put(id, KnowledgeTagReferenceCount.ZERO);
        }
        for (KnowledgeTagMapper.TagCountRow row : tagMapper.batchCountKnowledgeRefs(tenantId, kbId, tagIds)) {
            KnowledgeTagReferenceCount zero = result.getOrDefault(row.getTagId(), KnowledgeTagReferenceCount.ZERO);
            result.put(row.getTagId(), new KnowledgeTagReferenceCount(row.getCnt(), zero.chunkCount()));
        }
        for (KnowledgeTagMapper.TagCountRow row : tagMapper.batchCountChunkRefs(tenantId, kbId, tagIds)) {
            KnowledgeTagReferenceCount knowledgeOnly =
                    result.getOrDefault(row.getTagId(), KnowledgeTagReferenceCount.ZERO);
            result.put(row.getTagId(),
                    new KnowledgeTagReferenceCount(knowledgeOnly.knowledgeCount(), row.getCnt()));
        }
        return result;
    }
}
