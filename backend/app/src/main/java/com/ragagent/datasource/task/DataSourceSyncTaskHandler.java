package com.ragagent.datasource.task;

import com.ragagent.datasource.domain.sync.DataSourceSyncHandler;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.service.sync.DataSourceSyncExecutor;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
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
        // worker 线程没有请求上下文：按载荷租户进作用域，否则仓储读被 TenantLine 拒绝
        if (payload.tenantId() <= 0) {
            executor.handle(payload);
            return;
        }
        TenantContextSnapshot identity =
                TenantContextSnapshot.capture().withTenantId(payload.tenantId());
        TenantScope.run(identity, () -> executor.handle(payload));
    }
}
