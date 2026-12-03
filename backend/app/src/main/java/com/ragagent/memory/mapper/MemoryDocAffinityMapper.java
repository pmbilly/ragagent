package com.ragagent.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.memory.dto.MemoryDocAffinity;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code memory_doc_affinity} 的仓储。
 *
 * <p>唯一约束 {@code idx_mem_affinity_scope (tenant_id, subject_id, knowledge_id)}。</p>
 *
 * <p><b>一处刻意的行为</b>：{@code bump} 的 UPDATE 里
 * {@code title} 与 {@code knowledge_base_id} 是**条件写**——只有传进来的值非空才覆盖。
 * 这是为了不让一次没带标题的引用把已有标题冲成空串。</p>
 */
@Mapper
public interface MemoryDocAffinityMapper extends BaseMapper<MemoryDocAffinity> {

    /** 文档亲和插入：冲突时什么都不做（hits 起始 0，真值来自自增）。 */
    int insertIfAbsentPostgres(@Param("r") MemoryDocAffinity row);

    /** H2 没有 {@code ON CONFLICT}——等价的条件插入。 */
    int insertIfAbsentOther(@Param("r") MemoryDocAffinity row);

    /**
     * 命中数自增 UPDATE。
     *
     * <p>{@code title} / {@code knowledge_base_id} 走 {@code <if>}：
     * 只在非空时才写入，空值就保持原样。</p>
     */
    int bump(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
             @Param("knowledgeId") Long knowledgeId, @Param("title") String title,
             @Param("knowledgeBaseId") Long knowledgeBaseId, @Param("now") OffsetDateTime now);

    /** 按 knowledge_id 批量取命中数。 */
    List<MemoryDocAffinity> selectByKnowledgeIds(@Param("tenantId") long tenantId,
                                                 @Param("subjectId") String subjectId,
                                                 @Param("ids") List<Long> knowledgeIds);

    /** 最热文档：{@code hits DESC, last_used_at DESC}。 */
    List<MemoryDocAffinity> topAffinity(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                                        @Param("limit") int limit);

    MemoryDocAffinity selectScopedById(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                                       @Param("id") Long id);

    /** 熟悉文档的计数（{@code hits >= minHits}）。 */
    long countFamiliar(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                       @Param("minHits") int minHits);

    /** 熟悉文档的数据页。 */
    List<MemoryDocAffinity> listFamiliar(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                                         @Param("minHits") int minHits,
                                         @Param("limit") int limit, @Param("offset") int offset);

    /**
     * 带 scope 的物理删。
     *
     * <p>⚠️ 不能用 {@code deleteById}——只按主键会删掉别的主体的行。</p>
     */
    int deleteScoped(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                     @Param("id") Long id);

    /** 整 scope 的物理删。 */
    int deleteAllInScope(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId);
}
