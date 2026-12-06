package com.ragagent.auth.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.auth.api.SystemCode;
import com.ragagent.auth.system.service.RuntimeJobViewService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jobrunr.jobs.Job;
import org.jobrunr.jobs.JobDetails;
import org.jobrunr.jobs.states.EnqueuedState;
import org.jobrunr.jobs.states.ScheduledState;
import org.jobrunr.jobs.states.StateName;
import org.jobrunr.storage.JobNotFoundException;
import org.jobrunr.storage.JobStats;
import org.jobrunr.storage.Page;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.navigation.PageRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** JobRunr 投影：概览计数、状态映射、标签读取与线格式键名。 */
class RuntimeJobViewServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    void storageAbsentFallsBackToUnavailable() {
        RuntimeJobViewService service = new RuntimeJobViewService(provider(null));

        assertThat(service.snapshot().available()).isFalse();
        assertThat(service.snapshot().queues()).isEmpty();
        assertThat(service.tasks(RuntimeJobViewService.JOBRUNR_QUEUE, "pending", 20, null).available())
                .isFalse();
    }

    @Test
    void queueSnapshotMapsJobStats() {
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobStats()).thenReturn(new JobStats(
                NOW, 100L, 5L, 6L, 10L, 3L, 7L, 8L, 9L, 2L, 1, 2));
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        RuntimeJobViewService.QueueSnapshot snapshot = service.snapshot();

        assertThat(snapshot.available()).isTrue();
        assertThat(snapshot.timestamp()).isEqualTo(NOW.getEpochSecond());
        RuntimeJobViewService.QueueRow row = (RuntimeJobViewService.QueueRow) snapshot.queues().get(0);
        assertThat(row.name()).isEqualTo(RuntimeJobViewService.JOBRUNR_QUEUE);
        assertThat(row.size()).isEqualTo(100);
        assertThat(row.pending()).isEqualTo(15);      // enqueued + awaiting
        assertThat(row.active()).isEqualTo(3);
        assertThat(row.scheduled()).isEqualTo(6);
        assertThat(row.retry()).isZero();
        assertThat(row.archived()).isEqualTo(7);
        assertThat(row.completed()).isEqualTo(8);
        assertThat(row.processed()).isEqualTo(9);
        assertThat(row.latencyMs()).isNull();
        assertThat(row.memoryUsageBytes()).isNull();
    }

    @Test
    void taskPageMapsJobStateAndLabels() throws Exception {
        Job job = new Job(UUID.randomUUID(),
                new JobDetails("com.ragagent.config.OutboxJobRequest", null, "run", List.of()),
                new EnqueuedState(NOW));
        job.setJobName("memory:extract");
        job.setLabels(List.of("outbox", "tenant:910003", "dedupe:mem-t-1"));
        job.setAmountOfRetries(3);
        job.failed("boom", new IllegalStateException("boom"));

        StorageProvider storage = mock(StorageProvider.class);
        @SuppressWarnings("unchecked")
        Page<Job> page = mock(Page.class);
        when(page.getItems()).thenReturn(List.of(job));
        when(page.hasNextPage()).thenReturn(true);
        when(page.getNextPageRequest()).thenReturn("order=createdAt ASC&offset=20&limit=20");
        when(storage.getJobs(eq(StateName.FAILED), any(PageRequest.class))).thenReturn(page);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        RuntimeJobViewService.TaskPage tasks = service.tasks(
                RuntimeJobViewService.JOBRUNR_QUEUE, "archived", 20, null);

        assertThat(tasks.available()).isTrue();
        assertThat(tasks.hasMore()).isTrue();
        assertThat(tasks.nextCursor()).isEqualTo("order=createdAt ASC&offset=20&limit=20");
        RuntimeJobViewService.TaskRow row = (RuntimeJobViewService.TaskRow) tasks.tasks().get(0);
        assertThat(row.id()).isEqualTo(job.getId().toString());
        assertThat(row.type()).isEqualTo("memory:extract");
        assertThat(row.state()).isEqualTo("archived");
        assertThat(row.retried()).isEqualTo(1);
        assertThat(row.maxRetry()).isEqualTo(3);
        assertThat(row.lastError()).isEqualTo("boom");
        assertThat(row.tenantId()).isEqualTo("910003");
        assertThat(row.taskId()).isEqualTo("mem-t-1");
        assertThat(row.enqueuedAt()).isEqualTo(NOW.toString());
        assertThat(row.allowedActions()).containsExactly("run_now", "delete");

        String json = JsonMappers.lenient().writeValueAsString(row);
        assertThat(json)
                .contains("\"last_error\":\"boom\"")
                .contains("\"last_failed_at\":")
                .contains("\"allowed_actions\":[\"run_now\",\"delete\"]");
    }

    @Test
    void retryAndLegacyQueuesHaveNoJobRunrPage() {
        StorageProvider storage = mock(StorageProvider.class);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        RuntimeJobViewService.TaskPage retry = service.tasks(
                RuntimeJobViewService.JOBRUNR_QUEUE, "retry", 20, null);
        assertThat(retry.available()).isTrue();
        assertThat(retry.tasks()).isEmpty();

        RuntimeJobViewService.TaskPage legacy = service.tasks("default", "pending", 20, null);
        assertThat(legacy.available()).isFalse();
        assertThat(legacy.tasks()).isEmpty();
    }

    @Test
    void scheduledJobOffersRunNowOnly() throws Exception {
        UUID id = UUID.randomUUID();
        Job job = new Job(id, details(), new ScheduledState(NOW));
        StorageProvider storage = mock(StorageProvider.class);
        @SuppressWarnings("unchecked")
        Page<Job> page = mock(Page.class);
        when(page.getItems()).thenReturn(List.of(job));
        when(storage.getJobs(eq(StateName.SCHEDULED), any(PageRequest.class))).thenReturn(page);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        RuntimeJobViewService.TaskPage tasks = service.tasks(
                RuntimeJobViewService.JOBRUNR_QUEUE, "scheduled", 20, null);

        RuntimeJobViewService.TaskRow row = (RuntimeJobViewService.TaskRow) tasks.tasks().get(0);
        assertThat(row.allowedActions()).containsExactly("run_now");
    }

    @Test
    void runNowRequeuesFailedJob() {
        UUID id = UUID.randomUUID();
        Job job = failedJob(id);
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobById(id)).thenReturn(job);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        service.mutateTask(RuntimeJobViewService.JOBRUNR_QUEUE, id.toString(), "run_now");

        assertThat(job.getState()).isEqualTo(StateName.ENQUEUED);
        verify(storage).save(job);
    }

    @Test
    void deleteRemovesFailedJob() {
        UUID id = UUID.randomUUID();
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobById(id)).thenReturn(failedJob(id));
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        service.mutateTask(RuntimeJobViewService.JOBRUNR_QUEUE, id.toString(), "delete");

        verify(storage).deletePermanently(id);
    }

    @Test
    void cancelIsNotSupported() {
        UUID id = UUID.randomUUID();
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobById(id)).thenReturn(failedJob(id));
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        assertThatThrownBy(() -> service.mutateTask(
                RuntimeJobViewService.JOBRUNR_QUEUE, id.toString(), "cancel"))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.BAD_REQUEST.code()));
    }

    @Test
    void runNowOnEnqueuedJobIsConflict() {
        UUID id = UUID.randomUUID();
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobById(id)).thenReturn(new Job(id, details(), new EnqueuedState(NOW)));
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        assertThatThrownBy(() -> service.mutateTask(
                RuntimeJobViewService.JOBRUNR_QUEUE, id.toString(), "run_now"))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.appError().httpCode()).isEqualTo(409));
    }

    @Test
    void unknownTaskIsNotFound() {
        UUID id = UUID.randomUUID();
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.getJobById(id)).thenThrow(new JobNotFoundException(id));
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        assertThatThrownBy(() -> service.mutateTask(
                RuntimeJobViewService.JOBRUNR_QUEUE, id.toString(), "delete"))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.NOT_FOUND.code()));
    }

    @Test
    void legacyQueueIsUnavailable() {
        StorageProvider storage = mock(StorageProvider.class);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        assertThatThrownBy(() -> service.mutateTask("default", UUID.randomUUID().toString(), "run_now"))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.appError().businessCode())
                                .isEqualTo(SystemCode.TASK_QUEUE_UNAVAILABLE.code()));
    }

    @Test
    void purgeDeletesFailedJobs() {
        StorageProvider storage = mock(StorageProvider.class);
        when(storage.deleteJobsPermanently(eq(StateName.FAILED), any(Instant.class))).thenReturn(3);
        RuntimeJobViewService service = new RuntimeJobViewService(provider(storage));

        assertThat(service.purgeArchived(RuntimeJobViewService.JOBRUNR_QUEUE)).isEqualTo(3);

        verify(storage).deleteJobsPermanently(eq(StateName.FAILED), any(Instant.class));
    }

    private static Job failedJob(UUID id) {
        Job job = new Job(id, details(), new EnqueuedState(NOW));
        job.failed("boom", new IllegalStateException("boom"));
        return job;
    }

    private static JobDetails details() {
        return new JobDetails("com.ragagent.config.OutboxJobRequest", null, "run", List.of());
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<StorageProvider> provider(StorageProvider storage) {
        ObjectProvider<StorageProvider> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(storage);
        return provider;
    }
}
