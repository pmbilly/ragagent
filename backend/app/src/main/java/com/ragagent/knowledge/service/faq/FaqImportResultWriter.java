package com.ragagent.knowledge.service.faq;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.faq.FaqChunkMetadataCodec;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.dto.faq.FaqImportResult;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入结果统计与落库：最终计数归一后写入
 * {@code knowledges.last_faq_import_result}；结果消息文案也由此组装。
 */
@Component
final class FaqImportResultWriter {

    private static final Logger log = LoggerFactory.getLogger(FaqImportResultWriter.class);

    private final KnowledgeRepository knowledgeRepository;

    FaqImportResultWriter(KnowledgeRepository knowledgeRepository) {
        this.knowledgeRepository = knowledgeRepository;
    }

    void saveImportResultToDatabase(FaqImportJob job, FaqImportProgress progress, int originalTotalEntries) {
        Knowledge knowledge = knowledgeRepository.findById(
                IdCodec.required(job.knowledgeId(), "knowledge_id"));
        if (knowledge == null) {
            log.debug("FAQ import task {}: knowledge not found for result save", job.taskId());
            return;
        }
        int skippedCount = originalTotalEntries - progress.successCount()
                - progress.partialFailedCount() - progress.failedCount();
        if (skippedCount < 0) {
            skippedCount = 0;
        }
        long processingTime = Instant.now().getEpochSecond() - progress.createdAt();
        FaqImportResult result = new FaqImportResult(originalTotalEntries, progress.successCount(),
                progress.failedCount(), progress.partialFailedCount(), skippedCount,
                progress.mergedCount(), progress.addedCount(), job.mode(),
                OffsetDateTime.now(), job.taskId(),
                progress.failedEntriesUrl() == null || progress.failedEntriesUrl().isEmpty()
                        ? null : progress.failedEntriesUrl(),
                "open", processingTime);
        knowledge.setLastFaqImportResult(FaqChunkMetadataCodec.JSON.valueToTree(result));
        knowledge.setUpdatedAt(OffsetDateTime.now());
        knowledgeRepository.updateById(knowledge);
        log.info("Saved FAQ import result to database: knowledge_id={}, task={}, total={}, success={}, failed={}",
                job.knowledgeId(), job.taskId(), originalTotalEntries, progress.successCount(),
                progress.failedCount());
    }

    static String buildImportResultMessage(String prefix, FaqImportProgress p) {
        List<String> parts = new ArrayList<>();
        parts.add(prefix);
        parts.add("上传 " + p.total() + " 条");
        if (p.mergedCount() > 0) {
            parts.add("新增 " + p.addedCount() + " 条");
            parts.add("合并更新 " + p.mergedCount() + " 条");
        } else {
            parts.add("成功 " + p.successCount() + " 条");
        }
        if (p.failedCount() > 0) {
            parts.add("失败 " + p.failedCount() + " 条");
        }
        if (p.partialFailedCount() > 0) {
            parts.add("部分失败 " + p.partialFailedCount() + " 条");
        }
        return String.join(" / ", parts);
    }
}
