package com.ragagent.datasource.service.sync;

import com.ragagent.datasource.connector.rss.RssFetchState;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.FetchedItem;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.ConnectorException;
import com.ragagent.datasource.domain.sync.SyncCursor;
import com.ragagent.datasource.domain.sync.SyncResult;
import com.ragagent.datasource.repository.DataSourceRepository;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 一次性（批量）同步路径：fetchAll/fetchIncremental、条目灌入与游标落库。
 *
 * <p>"结果与错误同时有效"的语义装进 {@link FetchOutcome}：先 PartialFetch（结果在异常对象上），
 * 再 RssFetchState 兜底（全部 feed 失败但 cursor 仍值得落库）。</p>
 */
@Component
public final class BatchDataSourceSyncRunner {

    private static final Logger log = LoggerFactory.getLogger(BatchDataSourceSyncRunner.class);

    private final DataSourceItemWriter itemWriter;
    private final AutoTagProvider autoTagProvider;
    private final DataSourceRepository dsRepo;

    public BatchDataSourceSyncRunner(DataSourceItemWriter itemWriter,
            AutoTagProvider autoTagProvider, DataSourceRepository dsRepo) {
        this.itemWriter = itemWriter;
        this.autoTagProvider = autoTagProvider;
        this.dsRepo = dsRepo;
    }

    /** 一次抓取的三样产出（items / nextCursor / error，外加 warnings）。 */
    public record FetchOutcome(List<FetchedItem> items, SyncCursor nextCursor,
            RuntimeException error, List<String> warnings) {}

    /**
     * 批量抓取，把"结果与错误同时有效"的语义装进这个 record。
     *
     * <p>判定顺序：先 {@link ConnectorException.PartialFetch}（部分成功——结果在异常对象上，
     * 由 {@code RssFetchState} 带出来），再把 {@code RssFetchState} 当兜底
     * （全部 feed 失败——items 恒空，但 cursor 仍然值得落库）。
     * 剩下的一律算抓取失败。</p>
     */
    public FetchOutcome fetch(Connector connector, DataSourceConfig config,
            SyncCursor cursor, boolean full) {
        List<String> warnings = new ArrayList<>();
        try {
            if (full) {
                List<FetchedItem> items = connector.fetchAll(config, config.getResourceIds());
                return new FetchOutcome(items, null, null, warnings);
            }
            Connector.FetchIncrementalResult r = connector.fetchIncremental(config, cursor);
            List<FetchedItem> items = r == null ? null : r.items();
            SyncCursor next = r == null ? null : r.cursor();
            return new FetchOutcome(items, next, null, warnings);
        } catch (ConnectorException.PartialFetch partial) {
            // 部分成功：error 置 null、details 记成 warning
            warnings.addAll(partial.getDetails());
            if (partial instanceof RssFetchState state) {
                return new FetchOutcome(state.items(), state.cursor(), null, warnings);
            }
            return new FetchOutcome(null, null, null, warnings);
        } catch (RuntimeException e) {
            // 「全部失败」也是 RssFetchState（items 恒 null、cursor 可能有值）——
            // 失败分支上照样先把 cursor 带回去，由调用方落库后再记失败。
            SyncCursor next = e instanceof RssFetchState state
                    ? state.cursor() : null;
            return new FetchOutcome(null, next, e, warnings);
        }
    }

    /** 抓取失败后仍把 cursor 落下：短暂宕机后不该被迫全量重灌。 */
    public void persistCursorAfterFetchError(DataSource ds, SyncCursor nextCursor) {
        if (nextCursor == null) {
            return;
        }
        ds.setLastSyncCursor(nextCursor.toJSON());
        try {
            dsRepo.updateSyncState(ds);
        } catch (RuntimeException uerr) {
            log.warn("[datasource] failed to persist sync cursor after fetch error", uerr);
        }
    }

    /** 条目灌入：被要求取消时中止；单条失败由 itemWriter 计入结果。 */
    public void applyItems(DataSource ds, List<FetchedItem> items, SyncResult result) {
        if (items == null) {
            return;
        }
        List<String> autoTagIds = SyncAutoTags.resolve(autoTagProvider, ds);
        for (FetchedItem item : items) {
            if (Thread.currentThread().isInterrupted()) {
                break; // 被要求取消：中止灌入
            }
            itemWriter.applyFetchedItem(ds, item, autoTagIds, result, true);
        }
    }
}
