package com.ragagent.knowledge.wiki.service.ingest;

import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestConstants;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestPayload;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestTask;
import com.ragagent.knowledge.wiki.repository.TaskPendingOpsRepository;
import com.ragagent.knowledge.wiki.repository.ingest.WikiIngestTaskQueue;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 后续触发调度：KB 还有待办 op 时再排一个 ingest 任务（短延迟防抖）。
 */
final class WikiIngestFollowUpScheduler {

    private static final Logger log = LoggerFactory.getLogger(WikiIngestFollowUpScheduler.class);

    private final TaskPendingOpsRepository pendingRepo;
    private final ObjectProvider<WikiIngestTaskQueue> taskQueueProvider;

    WikiIngestFollowUpScheduler(TaskPendingOpsRepository pendingRepo,
            ObjectProvider<WikiIngestTaskQueue> taskQueueProvider) {
        this.pendingRepo = pendingRepo;
        this.taskQueueProvider = taskQueueProvider;
    }

    /**
     * 若该 KB 的 {@code task_pending_ops} 里还有待办 op，就再排一个触发任务。
     *
     * <p>这只是在"批次排空了自己的认领窗口、但还有行剩下、且没有别的触发在排队"
     * （例如稳定的上传涓流）时兜底。standard 模式已经把 KB 的积压扇到并发的认领批次上，
     * 因此这个短延迟通常只是轻量防抖，而不是在等锁释放。</p>
     *
     * <p>后续触发<b>不</b>带 TaskID，因此重复的后续触发不会被合并
     * ——它们最终都会看到空队列并廉价退出。</p>
     *
     * @param delay 常规场景传 {@link WikiIngestConstants#FOLLOW_UP_DELAY}；
     *              批次撞上上游限流时传 {@link WikiIngestConstants#RATE_LIMIT_BACKOFF}
     * @return 是否排上了后续
     */
    boolean schedule(WikiIngestPayload payload, Duration delay) {
        if (pendingRepo == null) {
            // 没有持久化队列就没有待办可查
            return false;
        }
        long count;
        try {
            count = pendingRepo.pendingCount(WikiIngestConstants.TASK_TYPE,
                    WikiIngestConstants.TASK_SCOPE, payload.knowledgeBaseId());
        } catch (Exception e) {
            return false;
        }
        if (count == 0) {
            return false;
        }

        log.info("wiki ingest: {} more documents pending for KB {}, scheduling follow-up in {}",
                count, payload.knowledgeBaseId(), delay);

        WikiIngestTaskQueue queue = taskQueueProvider.getIfAvailable();
        if (queue == null) {
            log.debug("wiki ingest: follow-up enqueue skipped (task queue not wired)");
            return false;
        }
        try {
            queue.enqueue(new WikiIngestTask(
                    WikiIngestTask.TYPE_WIKI_INGEST,
                    toJson(payload),
                    delay,
                    WikiIngestConstants.INGEST_MAX_RETRY,
                    Duration.ofMinutes(60), // 任务超时：60 分钟
                    ""));
        } catch (Exception e) {
            log.warn("wiki ingest: follow-up enqueue failed", e);
            return false;
        }
        return true;
    }

    private static String toJson(Object value) {
        try {
            return JsonMappers.lenient().writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize wiki payload", e);
        }
    }
}
