package com.ragagent.datasource.service.sync;

import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.sync.SyncCursor;

/**
 * 同步游标续跑规则：手动全量的第一次尝试丢 cursor，其余路径从上一次检查点续。
 */
public final class SyncCursorSupport {

    private SyncCursorSupport() {
    }

    /**
     * 决定流式抓取从哪个 cursor 续。
     *
     * <p>用户手动触发的全量同步在<b>第一次尝试</b>时丢掉 cursor（每条都重抓）；
     * 重试的全量同步与所有增量同步都从上次落下的检查点续跑——这样一次超时的运行
     * 会收敛，而不是每次重试都从头再来。</p>
     */
    public static SyncCursor streamStartCursor(DataSource ds, boolean forceFull, int attempt) {
        if (forceFull && attempt == 0) {
            return null;
        }
        return safeParseCursor(ds);
    }

    /** 解析 cursor；解析失败当作"没有 cursor"。 */
    public static SyncCursor safeParseCursor(DataSource ds) {
        try {
            return ds.parseSyncCursor();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
