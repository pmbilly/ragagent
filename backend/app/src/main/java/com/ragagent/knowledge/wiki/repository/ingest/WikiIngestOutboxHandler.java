package com.ragagent.knowledge.wiki.repository.ingest;

import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestSlotReleaser;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestTask;
import com.ragagent.knowledge.wiki.repository.TaskDeadLetterRepository;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** outbox {@code wiki:ingest} worker：超时中断、失败重试/死信、终态槽位收尾与原队列一致。 */
@Component
public class WikiIngestOutboxHandler implements OutboxTaskHandler {

    private static final Logger log = LoggerFactory.getLogger(WikiIngestOutboxHandler.class);

    private static final ScheduledExecutorService WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "wiki-outbox-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private final WikiIngestTaskRunner runner;

    public WikiIngestOutboxHandler(ObjectProvider<WikiIngestTaskHandler> handlerProvider,
            ObjectProvider<TaskDeadLetterRepository> deadLetterProvider,
            ObjectProvider<WikiIngestSlotReleaser> slotReleaserProvider) {
        this.runner = new WikiIngestTaskRunner(handlerProvider, deadLetterProvider, slotReleaserProvider);
    }

    @Override
    public String type() {
        return JobOutboxWikiIngestQueue.JOB_TYPE;
    }

    @Override
    public void handle(long outboxId, long tenantId, String payload, boolean terminal) {
        WikiIngestTask task = WikiQueuedTask.fromJson(payload).toTask();
        Throwable failure = null;
        Thread worker = Thread.currentThread();
        ScheduledFuture<?> watchdog = null;
        long timeoutMillis = task.timeout().toMillis();
        if (timeoutMillis > 0) {
            watchdog = WATCHDOG.schedule(() -> {
                log.warn("wiki task {} exceeded timeout {}ms, interrupting", task.type(), timeoutMillis);
                worker.interrupt();
            }, timeoutMillis, TimeUnit.MILLISECONDS);
        }
        try {
            failure = runner.dispatchOnce(task);
        } finally {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            Thread.interrupted();
        }
        if (failure == null) {
            return;
        }
        if (terminal) {
            runner.archive(task, failure, task.maxRetry() + 1);
        }
        throw new IllegalStateException("wiki task failed: " + task.type(), failure);
    }
}
