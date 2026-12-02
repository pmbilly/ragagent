package com.ragagent.datasource.task;

import com.ragagent.datasource.domain.sync.DataSourceSyncHandler;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.service.sync.DataSourceSyncExecutor;
import org.springframework.stereotype.Component;

/**
 * 队列消费入口：把同步任务交给执行器，与 CRUD service 解耦。
 *
 * <p>队列实现经 {@code ObjectProvider<DataSourceSyncHandler>} 解析本 bean；
 * 入口不参与数据源读写。</p>
 */
@Component
public class DataSourceSyncTaskHandler implements DataSourceSyncHandler {

    private final DataSourceSyncExecutor executor;

    public DataSourceSyncTaskHandler(DataSourceSyncExecutor executor) {
        this.executor = executor;
    }

    @Override
    public void handle(DataSourceSyncPayload payload) {
        executor.handle(payload);
    }
}
