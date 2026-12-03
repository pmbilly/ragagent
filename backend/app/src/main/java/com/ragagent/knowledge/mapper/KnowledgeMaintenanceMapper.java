package com.ragagent.knowledge.mapper;

import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 知识维护/启动恢复的系统通道 SQL。 */
@Mapper
public interface KnowledgeMaintenanceMapper {

    List<String> listStuckParseCandidates(@Param("pending") String pending,
                                          @Param("processing") String processing,
                                          @Param("finalizing") String finalizing,
                                          @Param("cutoff") OffsetDateTime cutoff);

    int recoverStuckParse(@Param("ids") List<String> ids,
                          @Param("failed") String failed,
                          @Param("errorMessage") String errorMessage,
                          @Param("pending") String pending,
                          @Param("processing") String processing,
                          @Param("finalizing") String finalizing);

    List<String> listAliveSpanKnowledgeIds(@Param("ids") List<String> ids,
                                           @Param("cutoff") OffsetDateTime cutoff);

    List<String> listDurableQueueDedupKeys(@Param("taskType") String taskType,
                                           @Param("scope") String scope,
                                           @Param("op") String op,
                                           @Param("dedupKeys") List<String> dedupKeys);

    int sweepStuckSummary(@Param("failed") String failed,
                          @Param("processing") String processing,
                          @Param("cutoff") OffsetDateTime cutoff);

    List<Long> listStuckKnowledgeIds(@Param("pending") String pending,
                                     @Param("processing") String processing,
                                     @Param("finalizing") String finalizing,
                                     @Param("deleting") String deleting);

    List<Long> listStuckKnowledgeIdsDistributed(@Param("pending") String pending,
                                                @Param("processing") String processing,
                                                @Param("finalizing") String finalizing,
                                                @Param("deleting") String deleting,
                                                @Param("taskType") String taskType,
                                                @Param("scope") String scope,
                                                @Param("op") String op);

    int resetStuckKnowledge(@Param("ids") List<Long> ids,
                            @Param("failed") String failed,
                            @Param("errorMessage") String errorMessage);

    List<Long> listResetKnowledgeIds(@Param("ids") List<Long> ids,
                                     @Param("failed") String failed,
                                     @Param("errorMessage") String errorMessage);

    int resetStuckSummary(@Param("failed") String failed,
                          @Param("pending") String pending,
                          @Param("processing") String processing);
}
