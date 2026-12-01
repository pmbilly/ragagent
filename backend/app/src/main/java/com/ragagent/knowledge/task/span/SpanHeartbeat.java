package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 入库心跳：root/stage 的 span 操作推进 {@code knowledge.updated_at}（housekeeping 判活）。
 *
 * <p>只对 root/stage 生效，fan-out 子 span 靠 spans 表自身 updated_at 观察；
 * 更新失败只告警，不阻断处理。</p>
 */
@Component
class SpanHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(SpanHeartbeat.class);

    private final KnowledgeRepository knowledgeRepository;

    SpanHeartbeat(KnowledgeRepository knowledgeRepository) {
        this.knowledgeRepository = knowledgeRepository;
    }

    void touch(String knowledgeId, String kind) {
        if (knowledgeId == null || knowledgeId.isEmpty()) {
            return;
        }
        if (!KnowledgeProcessingSpan.KIND_ROOT.equals(kind)
                && !KnowledgeProcessingSpan.KIND_STAGE.equals(kind)) {
            return;
        }
        try {
            knowledgeRepository.touchUpdatedAt(knowledgeId, OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] heartbeat update failed kid={}", knowledgeId, e);
        }
    }
}
