package com.ragagent.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.mapper.row.QuestionCandidateRow;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code chunks} 表 Mapper。SQL 在 {@code resources/mapper/knowledge/ChunkMapper.xml}：
 * 三个 jsonb 列两向 TypeHandler；动态 OR 范围与 CASE 批量更新逐字保留。
 */
@Mapper
public interface ChunkMapper extends BaseMapper<Chunk> {

    List<Long> selectIdsByTag(long kbId, long tagId);

    /** 全字段 UPDATE（seq_id 不写，deleted_at 可置空）。 */
    int updateAllFieldsExceptSeqId(@Param("c") Chunk chunk);

    /** FAQ 重复检测（standardQuestion IN / similarQuestions 交集）。 */
    Chunk findFaqDuplicateChunk(@Param("tenantId") long tenantId,
                                @Param("kbId") long kbId,
                                @Param("excludeChunkId") long excludeChunkId,
                                @Param("questions") List<String> questions);

    /** CASE 批量更新 content/is_enabled/tag_id/flags/status + updated_at=NOW()。 */
    int updateChunksCase(@Param("chunks") List<Chunk> chunks);

    /** 推荐问题候选：FAQ chunk。 */
    List<QuestionCandidateRow> listRecommendedFaqChunks(@Param("tenantId") long tenantId,
            @Param("kbIds") List<Long> kbIds, @Param("hasKb") boolean hasKb,
            @Param("knowledgeIds") List<Long> knowledgeIds, @Param("hasKnowledge") boolean hasKnowledge,
            @Param("tagIds") List<Long> tagIds, @Param("hasTag") boolean hasTag,
            @Param("limit") int limit);

    /** 推荐问题候选：metadata 含 generatedQuestions 的 text chunk。 */
    List<QuestionCandidateRow> listRecentDocumentChunksWithQuestions(@Param("tenantId") long tenantId,
            @Param("kbIds") List<Long> kbIds, @Param("hasKb") boolean hasKb,
            @Param("knowledgeIds") List<Long> knowledgeIds, @Param("hasKnowledge") boolean hasKnowledge,
            @Param("limit") int limit);
}
