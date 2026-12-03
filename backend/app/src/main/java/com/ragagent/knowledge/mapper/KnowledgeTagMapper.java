package com.ragagent.knowledge.mapper;

import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.mapper.row.TagIdentityRow;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * knowledge_tags + knowledge_tag_relations 访问。
 *
 * <p>SQL 在 {@code resources/mapper/knowledge/KnowledgeTagMapper.xml}；列别名保持 camel
 * （依赖 map-underscore-to-camel-case）。</p>
 */
@Mapper
public interface KnowledgeTagMapper {

    List<KnowledgeTag> selectTagsWithKnowledgeId(List<Long> knowledgeIds);

    List<KnowledgeTag> selectByTenantAndIds(long tenantId, List<Long> ids);

    int deleteRelations(long knowledgeId);

    List<Long> selectKnowledgeIdsByTagIds(long tenantId, long kbId, List<Long> tagIds);

    /** 推荐问题范围：按租户 + id 取标签身份。 */
    List<TagIdentityRow> findTagsByIds(@Param("tenantId") long tenantId, @Param("ids") List<Long> ids);

    /** 推荐问题范围：按 tags 取 knowledge id（保留旧 AgentQuestionMapper 的语义）。 */
    List<Long> listKnowledgeIdsByTagIdsForTenant(@Param("tenantId") long tenantId,
            @Param("kbId") long kbId, @Param("tagIds") List<Long> tagIds);

    int insertRelation(long knowledgeId, long tagId, long tenantId);

    KnowledgeTag selectByTenantAndSeqId(long tenantId, long seqId);

    List<KnowledgeTag> selectByTenantAndSeqIds(long tenantId, List<Long> seqIds);

    KnowledgeTag selectByTenantKbAndName(long tenantId, long kbId, String name);

    /** 排序 sort_order ASC, created_at DESC, seq_id DESC（seq_id 决胜 OFFSET 翻页）。 */
    List<KnowledgeTag> listByKB(long tenantId, long kbId, int limit, int offset);

    /** 插入（显式 seq_id——方言差异由 Repository 决定）。 */
    int insertTag(@Param("t") KnowledgeTag t);

    /** PG 专用插入：seq_id 由列默认序列分配。 */
    int insertTagPg(@Param("t") KnowledgeTag t);

    long maxSeqId();

    Long selectSeqIdById(long id);

    int deleteUnusedTags(long tenantId, long kbId);

    KnowledgeTag selectByTenantAndId(long tenantId, long id);

    List<KnowledgeTag> listByKBKeyword(long tenantId, long kbId,
                                       @Param("escapedKeyword") String escapedKeyword,
                                       @Param("limit") int limit,
                                       @Param("offset") int offset);

    long countByKB(long tenantId, long kbId,
                   @Param("escapedKeyword") String escapedKeyword);

    /** 按主键整行覆写（含零值）。 */
    int updateTag(@Param("t") KnowledgeTag t);

    int deleteByTenantAndId(long tenantId, long id);

    long countKnowledgeRefs(long tenantId, long kbId, long tagId);

    long countChunkRefs(long tenantId, long kbId, long tagId);

    List<TagCountRow> batchCountKnowledgeRefs(long tenantId, long kbId,
                                              @Param("tagIds") List<Long> tagIds);

    List<TagCountRow> batchCountChunkRefs(long tenantId, long kbId,
                                          @Param("tagIds") List<Long> tagIds);

    /** 分组计数投影行（列别名经 map-underscore → 属性）。 */
    class TagCountRow {
        private Long tagId;
        private long cnt;

        public Long getTagId() {
            return tagId;
        }

        public void setTagId(Long v) {
            tagId = v;
        }

        public long getCnt() {
            return cnt;
        }

        public void setCnt(long v) {
            cnt = v;
        }
    }
}
