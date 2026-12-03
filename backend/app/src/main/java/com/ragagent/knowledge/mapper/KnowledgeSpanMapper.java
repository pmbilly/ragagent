package com.ragagent.knowledge.mapper;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 处理 span 树的持久化语句（Task 8 从 KnowledgeSpanRepository 的 JdbcTemplate 迁入）。
 *
 * <p>PG 用 upsertPostgres（ON CONFLICT，只对非 NULL 内容列 DO UPDATE）；H2 走
 * countByKey → updateDynamic/insertRow。jsonb 三列两向 TypeHandler。</p>
 */
@Mapper
public interface KnowledgeSpanMapper {

    int upsertPostgres(@Param("row") KnowledgeProcessingSpan row);

    int insertRow(@Param("row") KnowledgeProcessingSpan row);

    int updateDynamic(@Param("row") KnowledgeProcessingSpan row,
                      @Param("now") OffsetDateTime now);

    int countByKey(@Param("knowledgeId") long knowledgeId,
                   @Param("attempt") int attempt,
                   @Param("spanId") String spanId);

    int maxAttempt(@Param("knowledgeId") long knowledgeId);

    List<KnowledgeProcessingSpan> listByAttempt(@Param("knowledgeId") long knowledgeId,
                                                @Param("attempt") int attempt);

    KnowledgeProcessingSpan getSpan(@Param("knowledgeId") long knowledgeId,
                                    @Param("attempt") int attempt,
                                    @Param("spanId") String spanId);

    List<KnowledgeProcessingSpan> listActiveChildren(@Param("knowledgeId") long knowledgeId,
            @Param("attempt") int attempt,
            @Param("parentIds") List<String> parentIds,
            @Param("pending") String pending,
            @Param("running") String running);

    int cancelByIds(@Param("knowledgeId") long knowledgeId,
                    @Param("attempt") int attempt,
                    @Param("ids") List<String> ids,
                    @Param("errorCode") String errorCode,
                    @Param("errorMessage") String errorMessage);

    int cancelAllOpen(@Param("knowledgeId") long knowledgeId,
                      @Param("attempt") int attempt,
                      @Param("errorCode") String errorCode,
                      @Param("errorMessage") String errorMessage,
                      @Param("now") OffsetDateTime now,
                      @Param("pending") String pending,
                      @Param("running") String running);

    int cancelOpenByName(@Param("knowledgeId") long knowledgeId,
                         @Param("attempt") int attempt,
                         @Param("name") String name,
                         @Param("errorCode") String errorCode,
                         @Param("errorMessage") String errorMessage,
                         @Param("now") OffsetDateTime now,
                         @Param("pending") String pending,
                         @Param("running") String running);

    Long resolveTenantId(@Param("knowledgeId") long knowledgeId);
}
