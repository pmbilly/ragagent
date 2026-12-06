package com.ragagent.auth.system.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ragagent.auth.api.SystemCode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jobrunr.jobs.Job;
import org.jobrunr.jobs.states.EnqueuedState;
import org.jobrunr.jobs.states.FailedState;
import org.jobrunr.jobs.states.JobState;
import org.jobrunr.jobs.states.ProcessingState;
import org.jobrunr.jobs.states.ScheduledState;
import org.jobrunr.jobs.states.StateName;
import org.jobrunr.jobs.states.SucceededState;
import org.jobrunr.storage.JobNotFoundException;
import org.jobrunr.storage.JobStats;
import org.jobrunr.storage.Page;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.navigation.OffsetBasedPageRequest;
import org.jobrunr.storage.navigation.PageRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 运行时任务视图：把 JobRunr 存储投影为管理端 {@code runtime/queues} 与
 * {@code runtime/queues/{queue}/tasks} 的响应项。
 *
 * <p><b>队列粒度</b>：JobRunr 用单张 {@code jobrunr_jobs} 表承载全部后台任务，
 * 没有上游 asynq 的“多命名队列”。因此概览返回一个聚合行 {@code jobrunr}，
 * 计数取自 {@link JobStats}。{@code retry} 无独立状态（待重试任务落
 * {@code SCHEDULED}），置 0；{@code latency_ms}/{@code memory_usage_bytes}
 * 无等价指标，置 null。</p>
 *
 * <p><b>任务粒度</b>：按 JobRunr 状态分页列出；{@code retry} 无等价状态 → 空页。
 * 任务类型取 job 名（中继写入的 outbox jobType），租户与去重键从 job 标签读取。
 * 动作端点只开放 JobRunr OSS 可保证的 {@code run_now} 与 {@code delete}；
 * {@code cancel} 对 active 任务没有可靠语义，不对外声明。</p>
 *
 * <p>存储 Bean 不存在（未启用 JobRunr 的测试档）时整体退化为不可用，
 * 不创建任何连接。</p>
 */
@Service
public class RuntimeJobViewService {

    /** 聚合队列名：管理端据此打开任务页。 */
    public static final String JOBRUNR_QUEUE = "jobrunr";

    private static final Logger log = LoggerFactory.getLogger(RuntimeJobViewService.class);
    private static final String ORDER = "createdAt ASC";

    private final ObjectProvider<StorageProvider> storage;

    public RuntimeJobViewService(ObjectProvider<StorageProvider> storage) {
        this.storage = storage;
    }

    /** 概览快照：可用性、聚合队列行、统计时间戳（epoch 秒）。 */
    public QueueSnapshot snapshot() {
        try {
            StorageProvider provider = storage.getIfAvailable();
            if (provider == null) {
                return unavailableSnapshot();
            }
            JobStats stats = provider.getJobStats();
            long timestamp = stats.getTimeStamp() == null
                    ? Instant.now().getEpochSecond()
                    : stats.getTimeStamp().getEpochSecond();
            return new QueueSnapshot(true, List.<Object>of(queueRow(stats)), timestamp);
        } catch (RuntimeException e) {
            log.warn("JobRunr runtime queue snapshot unavailable", e);
            return unavailableSnapshot();
        }
    }

    /** 单队列任务页；仅 {@link #JOBRUNR_QUEUE} 有数据，其余队列保持不可用。 */
    public TaskPage tasks(String queue, String state, int pageSize, String cursor) {
        if (!JOBRUNR_QUEUE.equals(queue)) {
            return new TaskPage(false, List.of(), pageSize, false, null);
        }
        StateName stateName = jobState(state);
        if (stateName == null) {
            return new TaskPage(true, List.of(), pageSize, false, null);
        }
        try {
            StorageProvider provider = storage.getIfAvailable();
            if (provider == null) {
                return new TaskPage(false, List.of(), pageSize, false, null);
            }
            Page<Job> page = provider.getJobs(stateName, pageRequest(cursor, pageSize));
            List<Object> rows = new ArrayList<>(page.getItems().size());
            for (Job job : page.getItems()) {
                rows.add(taskRow(job));
            }
            return new TaskPage(true, List.copyOf(rows), pageSize,
                    page.hasNextPage(), page.getNextPageRequest());
        } catch (RuntimeException e) {
            log.warn("JobRunr runtime task page unavailable: queue={} state={}", queue, state, e);
            return new TaskPage(false, List.of(), pageSize, false, null);
        }
    }

    private static QueueSnapshot unavailableSnapshot() {
        return new QueueSnapshot(false, List.of(), Instant.now().getEpochSecond());
    }

    private static QueueRow queueRow(JobStats stats) {
        return new QueueRow(
                JOBRUNR_QUEUE,
                JOBRUNR_QUEUE,
                0,
                count(stats.getTotal()),
                count(stats.getEnqueued()) + count(stats.getAwaiting()),
                count(stats.getProcessing()),
                count(stats.getScheduled()),
                0,
                count(stats.getFailed()),
                count(stats.getSucceeded()),
                count(stats.getAllTimeSucceeded()),
                count(stats.getFailed()),
                false,
                null,
                null);
    }

    private static long count(Long value) {
        return value == null ? 0 : value;
    }

    private static StateName jobState(String state) {
        return switch (state == null ? "" : state) {
            case "pending" -> StateName.ENQUEUED;
            case "active" -> StateName.PROCESSING;
            case "scheduled" -> StateName.SCHEDULED;
            case "archived" -> StateName.FAILED;
            case "completed" -> StateName.SUCCEEDED;
            default -> null;
        };
    }

    private static PageRequest pageRequest(String cursor, int pageSize) {
        if (cursor != null && !cursor.isBlank()) {
            try {
                return OffsetBasedPageRequest.fromString(cursor);
            } catch (RuntimeException e) {
                log.debug("ignoring malformed runtime task cursor: {}", cursor, e);
            }
        }
        return new OffsetBasedPageRequest(ORDER, 0L, pageSize);
    }

    private static TaskRow taskRow(Job job) {
        EnqueuedState enqueued = null;
        ScheduledState scheduled = null;
        ProcessingState processing = null;
        SucceededState succeeded = null;
        FailedState failure = null;
        int failures = 0;
        for (JobState jobState : job.getJobStates()) {
            if (jobState instanceof EnqueuedState state) {
                enqueued = state;
            } else if (jobState instanceof ScheduledState state) {
                scheduled = state;
            } else if (jobState instanceof ProcessingState state) {
                processing = state;
            } else if (jobState instanceof SucceededState state) {
                succeeded = state;
            } else if (jobState instanceof FailedState state) {
                failure = state;
                failures++;
            }
        }
        String tenantId = labelValue(job, "tenant:");
        return new TaskRow(
                String.valueOf(job.getId()),
                JOBRUNR_QUEUE,
                jobType(job),
                frontendState(job.getState()),
                allowedActions(job),
                failure == null ? null : failure.getMessage(),
                instant(failure == null ? null : failure.getUpdatedAt()),
                instant(scheduled == null ? null : scheduled.getScheduledAt()),
                instant(processing == null ? null : processing.getUpdatedAt()),
                instant(succeeded == null ? null : succeeded.getUpdatedAt()),
                instant(enqueued == null ? null : enqueued.getCreatedAt()),
                failures,
                job.getAmountOfRetries() == null ? 0 : job.getAmountOfRetries(),
                false,
                processing == null ? null : processing.getServerName(),
                tenantId,
                labelValue(job, "dedupe:"));
    }

    private static String frontendState(StateName state) {
        if (state == null) {
            return "pending";
        }
        return switch (state) {
            case ENQUEUED, AWAITING -> "pending";
            case SCHEDULED -> "scheduled";
            case PROCESSING -> "active";
            case FAILED -> "archived";
            case SUCCEEDED -> "completed";
            default -> "archived";
        };
    }

    /** 前端按此门控按钮；只声明 JobRunr OSS 能保证的动作。 */
    private static List<String> allowedActions(Job job) {
        return switch (job.getState()) {
            case FAILED -> List.of("run_now", "delete");
            case SCHEDULED -> List.of("run_now");
            case SUCCEEDED -> List.of("delete");
            default -> List.of();
        };
    }

    /**
     * 执行任务动作：{@code run_now} 对 FAILED / SCHEDULED 重新入队；
     * {@code delete} 只对 FAILED / SUCCEEDED 永久删除。状态不匹配返回 409。
     */
    public void mutateTask(String queue, String taskId, String action) {
        requireJobRunrQueue(queue);
        UUID id = parseTaskId(taskId);
        StorageProvider provider = requireStorage();
        Job job;
        try {
            job = provider.getJobById(id);
        } catch (JobNotFoundException e) {
            throw BizException.of(FrameworkCode.NOT_FOUND, 404);
        }
        switch (action == null ? "" : action) {
            case "run_now" -> {
                requireState(job, StateName.FAILED, StateName.SCHEDULED);
                job.enqueue();
                provider.save(job);
            }
            case "delete" -> {
                requireState(job, StateName.FAILED, StateName.SUCCEEDED);
                provider.deletePermanently(id);
            }
            default -> throw BizException.of(FrameworkCode.BAD_REQUEST, 400);
        }
    }

    /** 清空当前所有失败（归档）任务，返回删除行数。 */
    public int purgeArchived(String queue) {
        requireJobRunrQueue(queue);
        return requireStorage().deleteJobsPermanently(StateName.FAILED, Instant.now());
    }

    private void requireJobRunrQueue(String queue) {
        if (!JOBRUNR_QUEUE.equals(queue)) {
            throw BizException.of(SystemCode.TASK_QUEUE_UNAVAILABLE, 503);
        }
    }

    private StorageProvider requireStorage() {
        StorageProvider provider = storage.getIfAvailable();
        if (provider == null) {
            throw BizException.of(SystemCode.TASK_QUEUE_UNAVAILABLE, 503);
        }
        return provider;
    }

    private static UUID parseTaskId(String taskId) {
        try {
            return UUID.fromString(taskId);
        } catch (RuntimeException e) {
            throw BizException.of(SystemCode.TASK_ID_INVALID, 400);
        }
    }

    private static void requireState(Job job, StateName... allowed) {
        StateName current = job.getState();
        for (StateName state : allowed) {
            if (state == current) {
                return;
            }
        }
        throw BizException.of(FrameworkCode.CONFLICT, 409);
    }

    private static String jobType(Job job) {
        String name = job.getJobName();
        if (name != null && !name.isBlank() && !name.endsWith("OutboxJobRequest")) {
            return name;
        }
        String fromLabel = labelValue(job, "jobType:");
        return fromLabel == null ? "outbox" : fromLabel;
    }

    private static String labelValue(Job job, String prefix) {
        for (String label : job.getLabels()) {
            if (label != null && label.startsWith(prefix)) {
                return label.substring(prefix.length());
            }
        }
        return null;
    }

    private static String instant(Instant value) {
        return value == null ? null : value.toString();
    }

    /** 概览快照。 */
    public record QueueSnapshot(boolean available, List<Object> queues, long timestamp) {
    }

    /** 概览中的聚合队列行（字段名与上游 asynq 视图保持一致）。 */
    public record QueueRow(
            String name,
            String pool,
            int weight,
            long size,
            long pending,
            long active,
            long scheduled,
            long retry,
            long archived,
            long completed,
            long processed,
            long failed,
            boolean paused,
            @JsonProperty("latency_ms") Long latencyMs,
            @JsonProperty("memory_usage_bytes") Long memoryUsageBytes) {
    }

    /** 任务页。 */
    public record TaskPage(boolean available, List<Object> tasks, int pageSize,
                           boolean hasMore, String nextCursor) {
    }

    /**
     * 任务行：单段字段名沿用管理端既有 camelCase，下划线字段显式声明。
     * 无法从 JobRunr 取得的知识库/文档等引用保持 null。
     */
    public record TaskRow(
            String id,
            String queue,
            String type,
            String state,
            @JsonProperty("allowed_actions") List<String> allowedActions,
            @JsonProperty("last_error") String lastError,
            @JsonProperty("last_failed_at") String lastFailedAt,
            String nextProcessAt,
            String startedAt,
            String completedAt,
            String enqueuedAt,
            int retried,
            int maxRetry,
            Boolean isOrphaned,
            String worker,
            String tenantId,
            String taskId) {
    }
}
