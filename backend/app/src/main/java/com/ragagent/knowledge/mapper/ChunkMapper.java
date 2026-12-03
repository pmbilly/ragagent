package com.ragagent.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.framework.persistence.PgJsonTypeHandler;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.mapper.row.QuestionCandidateRow;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
/** {@code chunks} 表的 MyBatis-Plus mapper。 */
public interface ChunkMapper extends BaseMapper<Chunk> {

    @Select("SELECT id FROM chunks WHERE knowledge_base_id = #{kbId} "
            + "AND tag_id = #{tagId} AND deleted_at IS NULL")
    List<Long> selectIdsByTag(long kbId, long tagId);

    /**
     * 全字段 UPDATE。
     * <p>写成显式 SQL 而不是 wrapper，是因为 wrapper 的 {@code set()} 不套实体上的
     * {@code typeHandler}（三个 json 列必须 3 参 set 或显式注解，见本仓约定）。
     * 三条 json 列挂 {@code PgJsonTypeHandler, jdbcType=OTHER}（null 也走 typeHandler）；
     * 可空时间列显式 {@code jdbcType=TIMESTAMP_WITH_TIMEZONE}（memory 模块同款先例）。</p>
     * <p>影响行数为 0 时不回退把整行再插回去；service 层总是先查后存，HTTP 面不可达该分支。</p>
     */
    @Update("UPDATE chunks SET "
            + "tenant_id = #{c.tenantId}, "
            + "knowledge_id = #{c.knowledgeId}, "
            + "knowledge_base_id = #{c.knowledgeBaseId}, "
            + "tag_id = #{c.tagId}, "
            + "content = #{c.content}, "
            + "source_content = #{c.sourceContent}, "
            + "content_revision = #{c.contentRevision}, "
            + "index_status = #{c.indexStatus}, "
            + "last_editor_id = #{c.lastEditorId}, "
            + "chunk_index = #{c.chunkIndex}, "
            + "is_enabled = #{c.isEnabled}, "
            + "flags = #{c.flags}, "
            + "status = #{c.status}, "
            + "start_at = #{c.startAt}, "
            + "end_at = #{c.endAt}, "
            + "pre_chunk_id = #{c.preChunkId}, "
            + "next_chunk_id = #{c.nextChunkId}, "
            + "chunk_type = #{c.chunkType}, "
            + "parent_chunk_id = #{c.parentChunkId}, "
            + "relation_chunks = #{c.relationChunks, typeHandler=com.ragagent.framework.persistence.PgJsonTypeHandler, "
            + "jdbcType=OTHER}, "
            + "indirect_relation_chunks = #{c.indirectRelationChunks, typeHandler=com.ragagent.framework.persistence.PgJsonTypeHandler, "
            + "jdbcType=OTHER}, "
            + "metadata = #{c.metadata, typeHandler=com.ragagent.framework.persistence.PgJsonTypeHandler, "
            + "jdbcType=OTHER}, "
            + "content_hash = #{c.contentHash}, "
            + "image_info = #{c.imageInfo}, "
            + "context_header = #{c.contextHeader}, "
            + "created_at = #{c.createdAt, jdbcType=TIMESTAMP_WITH_TIMEZONE}, "
            + "updated_at = #{c.updatedAt, jdbcType=TIMESTAMP_WITH_TIMEZONE}, "
            + "deleted_at = #{c.deletedAt, jdbcType=TIMESTAMP_WITH_TIMEZONE} "
            + "WHERE id = #{c.id} AND deleted_at IS NULL")
    int updateAllFieldsExceptSeqId(@Param("c") Chunk chunk);

    /**
     * （chunk）：standardQuestion IN / similarQuestions 数组交集。
     * status ∈ {default 0, stored 1, indexed 2}（stored 的兄弟请求也算，防重试插重行），
     * {@code @Results}（自定义 @Select 不套实体 typeHandler，本仓约定）。
     */
    @Select("<script>"
            + "SELECT id, metadata FROM chunks "
            + "WHERE knowledge_base_id = #{kbId} "
            + "AND chunk_type = 'faq' AND status IN (0, 1, 2) AND id != #{excludeChunkId} "
            + "AND deleted_at IS NULL "
            + "AND (metadata->>'standardQuestion' IN "
            + "<foreach collection='questions' item='q' open='(' close=')' separator=','>#{q}</foreach> "
            + "OR EXISTS (SELECT 1 FROM jsonb_array_elements_text("
            + "COALESCE(metadata->'similarQuestions', '[]'::jsonb)) elem "
            + "WHERE elem.value IN "
            + "<foreach collection='questions' item='q' open='(' close=')' separator=','>#{q}</foreach>)) "
            + "LIMIT 1"
            + "</script>")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "metadata", property = "metadata",
                    typeHandler = PgJsonTypeHandler.class),
    })
    Chunk findFaqDuplicateChunk(@Param("tenantId") long tenantId,
                                @Param("kbId") long kbId,
                                @Param("excludeChunkId") long excludeChunkId,
                                @Param("questions") List<String> questions);

    /**
     * CASE 批量更新
     * content / is_enabled / tag_id / flags / status + updated_at=NOW()
     * （一条语句一个时刻，排序敏感）。metadata / content_hash 不在此更新
     */
    @Update("<script>"
            + "UPDATE chunks SET "
            + "content = CASE <foreach collection='chunks' item='c'>WHEN id = #{c.id} THEN #{c.content}</foreach> ELSE content END, "
            + "is_enabled = CASE <foreach collection='chunks' item='c'>WHEN id = #{c.id} THEN #{c.isEnabled}</foreach> ELSE is_enabled END, "
            + "tag_id = CASE <foreach collection='chunks' item='c'>WHEN id = #{c.id} THEN #{c.tagId}</foreach> ELSE tag_id END, "
            + "flags = CASE <foreach collection='chunks' item='c'>WHEN id = #{c.id} THEN #{c.flags}</foreach> ELSE flags END, "
            + "status = CASE <foreach collection='chunks' item='c'>WHEN id = #{c.id} THEN #{c.status}</foreach> ELSE status END, "
            + "updated_at = NOW() "
            + "WHERE id IN <foreach collection='chunks' item='c' open='(' close=')' separator=','>#{c.id}</foreach> "
            + "AND deleted_at IS NULL"
            + "</script>")
    int updateChunksCase(@Param("chunks") List<Chunk> chunks);

    /**
     * 推荐问题候选：FAQ chunk（flags 奇数 = 推荐标记；kb/knowledge/tag 三范围 OR）。
     * 自 agentmanagement 的 AgentQuestionMapper 迁入（表属主 knowledge）。
     */
    @Select("""
            <script>
            SELECT id, knowledge_id AS "knowledgeId", knowledge_base_id AS "knowledgeBaseId",
                   CAST(metadata AS VARCHAR(1048576)) AS "metadata" FROM chunks
            WHERE tenant_id = #{tenantId} AND chunk_type = 'faq'
            AND status IN (0, 2) AND is_enabled = TRUE AND MOD(flags, 2) &lt;&gt; 0
            AND deleted_at IS NULL
            <if test='hasKb or hasKnowledge or hasTag'> AND (
            <trim prefixOverrides='OR '>
            <if test='hasKb'>knowledge_base_id IN
            <foreach item='i' collection='kbIds' open='(' separator=',' close=')'>#{i}</foreach>
            </if>
            <if test='hasKnowledge'><if test="hasKb"> OR </if>knowledge_id IN
            <foreach item='i' collection='knowledgeIds' open='(' separator=',' close=')'>#{i}</foreach>
            </if>
            <if test='hasTag'><if test="hasKb or hasKnowledge"> OR </if>tag_id IN
            <foreach item='i' collection='tagIds' open='(' separator=',' close=')'>#{i}</foreach>
            </if>
            </trim>)</if>
            ORDER BY RANDOM() LIMIT #{limit}
            </script>
            """)
    List<QuestionCandidateRow> listRecommendedFaqChunks(@Param("tenantId") long tenantId,
            @Param("kbIds") List<Long> kbIds, @Param("hasKb") boolean hasKb,
            @Param("knowledgeIds") List<Long> knowledgeIds, @Param("hasKnowledge") boolean hasKnowledge,
            @Param("tagIds") List<Long> tagIds, @Param("hasTag") boolean hasTag,
            @Param("limit") int limit);

    /**
     * 推荐问题候选：metadata 含 generatedQuestions 的 text chunk。
     * 自 agentmanagement 的 AgentQuestionMapper 迁入（表属主 knowledge）。
     */
    @Select("""
            <script>
            SELECT id, knowledge_id AS "knowledgeId", knowledge_base_id AS "knowledgeBaseId",
                   CAST(metadata AS VARCHAR(1048576)) AS "metadata" FROM chunks
            WHERE tenant_id = #{tenantId} AND chunk_type = 'text'
            AND status IN (0, 2) AND is_enabled = TRUE
            AND deleted_at IS NULL
            AND metadata IS NOT NULL
            AND CAST(metadata AS VARCHAR(1048576)) LIKE '%generatedQuestions%'
            <if test='hasKb and hasKnowledge'> AND (knowledge_base_id IN
            <foreach item='i' collection='kbIds' open='(' separator=',' close=')'>#{i}</foreach>
             OR knowledge_id IN
            <foreach item='i' collection='knowledgeIds' open='(' separator=',' close=')'>#{i}</foreach>)
            </if>
            <if test='!hasKb and hasKnowledge'> AND knowledge_id IN
            <foreach item='i' collection='knowledgeIds' open='(' separator=',' close=')'>#{i}</foreach>
            </if>
            <if test='hasKb and !hasKnowledge'> AND knowledge_base_id IN
            <foreach item='i' collection='kbIds' open='(' separator=',' close=')'>#{i}</foreach>
            </if>
            ORDER BY RANDOM() LIMIT #{limit}
            </script>
            """)
    List<QuestionCandidateRow> listRecentDocumentChunksWithQuestions(@Param("tenantId") long tenantId,
            @Param("kbIds") List<Long> kbIds, @Param("hasKb") boolean hasKb,
            @Param("knowledgeIds") List<Long> knowledgeIds, @Param("hasKnowledge") boolean hasKnowledge,
            @Param("limit") int limit);
}
