package com.ragagent.knowledge.repository;

import com.ragagent.knowledge.mapper.KnowledgeMaintenanceMapper;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 知识维护/启动恢复的仓储门面：Service 只依赖本类，Mapper 留在
 * 持久层边界内。SQL 在 {@code KnowledgeMaintenanceMapper.xml}；调用方在系统作用域。
 */
@Repository
public class KnowledgeMaintenanceRepository {

    private final KnowledgeMaintenanceMapper mapper;

    public KnowledgeMaintenanceRepository(KnowledgeMaintenanceMapper mapper) {
        this.mapper = mapper;
    }

    public List<String> listStuckParseCandidates(String pending, String processing,
                                                 String finalizing, OffsetDateTime cutoff) {
        return mapper.listStuckParseCandidates(pending, processing, finalizing, cutoff);
    }

    public int recoverStuckParse(List<String> ids, String failed, String errorMessage,
                                 String pending, String processing, String finalizing) {
        return mapper.recoverStuckParse(ids, failed, errorMessage, pending, processing, finalizing);
    }

    public List<String> listAliveSpanKnowledgeIds(List<String> ids, OffsetDateTime cutoff) {
        return mapper.listAliveSpanKnowledgeIds(ids, cutoff);
    }

    public List<String> listDurableQueueDedupKeys(String taskType, String scope, String op,
                                                  List<String> dedupKeys) {
        return mapper.listDurableQueueDedupKeys(taskType, scope, op, dedupKeys);
    }

    public int sweepStuckSummary(String failed, String processing, OffsetDateTime cutoff) {
        return mapper.sweepStuckSummary(failed, processing, cutoff);
    }

    public List<Long> listStuckKnowledgeIds(String pending, String processing,
                                            String finalizing, String deleting) {
        return mapper.listStuckKnowledgeIds(pending, processing, finalizing, deleting);
    }

    public List<Long> listStuckKnowledgeIdsDistributed(String pending, String processing,
                                                       String finalizing, String deleting,
                                                       String taskType, String scope, String op) {
        return mapper.listStuckKnowledgeIdsDistributed(
                pending, processing, finalizing, deleting, taskType, scope, op);
    }

    public int resetStuckKnowledge(List<Long> ids, String failed, String errorMessage) {
        return mapper.resetStuckKnowledge(ids, failed, errorMessage);
    }

    public List<Long> listResetKnowledgeIds(List<Long> ids, String failed, String errorMessage) {
        return mapper.listResetKnowledgeIds(ids, failed, errorMessage);
    }

    public int resetStuckSummary(String failed, String pending, String processing) {
        return mapper.resetStuckSummary(failed, pending, processing);
    }
}
