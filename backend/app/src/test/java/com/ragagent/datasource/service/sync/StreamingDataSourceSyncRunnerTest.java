package com.ragagent.datasource.service.sync;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.DataSourceConstants;
import com.ragagent.datasource.domain.FetchedItem;
import com.ragagent.datasource.domain.Resource;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.StreamHandler;
import com.ragagent.datasource.domain.connector.StreamingConnector;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.SyncCursor;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.domain.sync.TaskInitiator;
import com.ragagent.datasource.repository.DataSourceRepository;
import com.ragagent.datasource.repository.SyncLogRepository;
import com.ragagent.framework.tenant.TenantConfigLookup;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 流式同步路径的既有行为：emit/checkpoint、租户缺失、抓取失败与中断。 */
class StreamingDataSourceSyncRunnerTest {

    private final TenantConfigLookup tenantService = mock(TenantConfigLookup.class);
    private final DataSourceItemWriter itemWriter = mock(DataSourceItemWriter.class);
    private final DataSourceRepository dsRepo = mock(DataSourceRepository.class);
    private final SyncLogRepository syncLogRepo = mock(SyncLogRepository.class);
    private final DataSourceSyncResultService resultService = mock(DataSourceSyncResultService.class);
    private final DataSourceSyncAuditWriter auditWriter = mock(DataSourceSyncAuditWriter.class);
    private final AutoTagProvider autoTagProvider = (kbId, name) -> null;
    private final StreamingDataSourceSyncRunner runner = new StreamingDataSourceSyncRunner(
            tenantService, itemWriter, dsRepo, syncLogRepo, resultService, auditWriter,
            autoTagProvider);

    @Test
    @DisplayName("emit 一条即灌一条；checkpoint 落 cursor 与计数")
    void emitAndCheckpoint() {
        when(tenantService.exists(1L)).thenReturn(true);
        SyncCursor checkpoint = new SyncCursor();
        FetchedItem item = new FetchedItem();
        item.setExternalId("ext-1");
        DataSource ds = dataSource();
        StreamingConnector connector = fakeStream((config, cursor, handler) -> {
            handler.emit(item);
            handler.checkpoint(checkpoint);
            return checkpoint;
        }, null);

        runner.run(connector, ds, syncLog(), new DataSourceConfig(), payload(), false, auditTask());

        verify(itemWriter).applyFetchedItem(eq(ds), eq(item), any(), any(), anyBoolean());
        verify(dsRepo).updateSyncState(any(DataSource.class));
        verify(syncLogRepo).updateResult(any(SyncLog.class));
        verify(resultService).updateSyncRunResult(any(), any(), any(), any(), any(), any(),
                eq(false), any());
    }

    @Test
    @DisplayName("租户不存在：标失败并上抛 tenant not found")
    void missingTenantFails() {
        when(tenantService.exists(1L)).thenReturn(false);

        assertThatThrownBy(() -> runner.run(fakeStream((c, cur, h) -> cur, null), dataSource(),
                syncLog(), new DataSourceConfig(), payload(), false, auditTask()))
                .hasMessageContaining("tenant not found");
        verify(resultService).updateSyncRunResult(any(), any(), any(), any(),
                eq(DataSourceConstants.SYNC_LOG_STATUS_FAILED),
                eq("Failed to get tenant info: tenant not found"), eq(false), any());
    }

    @Test
    @DisplayName("抓取失败：结果按原文案落 failed 后上抛")
    void fetchFailureFails() {
        when(tenantService.exists(1L)).thenReturn(true);
        IllegalStateException boom = new IllegalStateException("boom");

        assertThatThrownBy(() -> runner.run(fakeStream((c, cur, h) -> {
            throw boom;
        }, null), dataSource(), syncLog(), new DataSourceConfig(), payload(), false, auditTask()))
                .isSameAs(boom);
        verify(resultService).updateSyncRunResult(any(), any(), any(), any(),
                eq(DataSourceConstants.SYNC_LOG_STATUS_FAILED), eq("Fetch failed: boom"), eq(false), any());
    }

    @Test
    @DisplayName("流内 emit 时线程已中断：以 sync canceled 中止")
    void emitWhenInterruptedCancels() {
        when(tenantService.exists(1L)).thenReturn(true);
        try {
            Thread.currentThread().interrupt();
            assertThatThrownBy(() -> runner.run(fakeStream((c, cur, h) -> {
                h.emit(new FetchedItem());
                return cur;
            }, null), dataSource(), syncLog(), new DataSourceConfig(), payload(), false,
                    auditTask()))
                    .hasMessageContaining("sync canceled");
            verify(itemWriter, never()).applyFetchedItem(any(), any(), any(), any(), anyBoolean());
        } finally {
            Thread.interrupted();
        }
    }

    private static DataSource dataSource() {
        DataSource ds = new DataSource();
        ds.setId("ds-1");
        ds.setTenantId(1L);
        ds.setKnowledgeBaseId("kb-1");
        ds.setName("src");
        ds.setType("rss");
        ds.setSyncMode(DataSourceConstants.SYNC_MODE_INCREMENTAL);
        return ds;
    }

    private static SyncLog syncLog() {
        SyncLog log = new SyncLog();
        log.setId("log-1");
        return log;
    }

    private static DataSourceSyncPayload payload() {
        return new DataSourceSyncPayload(TaskInitiator.empty(), "manual", "ds-1", 1L, "log-1",
                false, 0);
    }

    private static DataSourceSyncAuditWriter.ActivityTask auditTask() {
        return new DataSourceSyncAuditWriter.ActivityTask("", "manual");
    }

    @FunctionalInterface
    private interface StreamBody {
        SyncCursor fetch(DataSourceConfig config, SyncCursor cursor, StreamHandler handler);
    }

    private static StreamingConnector fakeStream(StreamBody body, RuntimeException validateFailure) {
        return new StreamingConnector() {
            @Override
            public String type() {
                return "rss";
            }

            @Override
            public void validate(DataSourceConfig config) {
                if (validateFailure != null) {
                    throw validateFailure;
                }
            }

            @Override
            public List<Resource> listResources(DataSourceConfig config, String parentId) {
                return List.of();
            }

            @Override
            public List<String> resolveResourceAncestors(DataSourceConfig config,
                    List<String> resourceIds) {
                return List.of();
            }

            @Override
            public List<FetchedItem> fetchAll(DataSourceConfig config, List<String> resourceIds) {
                return List.of();
            }

            @Override
            public Connector.FetchIncrementalResult fetchIncremental(DataSourceConfig config,
                    SyncCursor cursor) {
                return new Connector.FetchIncrementalResult(List.of(), cursor);
            }

            @Override
            public SyncCursor fetchStream(DataSourceConfig config, SyncCursor cursor,
                    StreamHandler handler) {
                return body.fetch(config, cursor, handler);
            }
        };
    }
}
