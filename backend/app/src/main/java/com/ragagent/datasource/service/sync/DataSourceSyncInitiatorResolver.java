package com.ragagent.datasource.service.sync;

import com.ragagent.datasource.domain.sync.TaskInitiator;
import com.ragagent.framework.tenant.TenantContext;

/**
 * 同步任务发起人解析：从当前上下文取发起人。
 *
 * <p>合成用户（API-Key 主体）刻意留空——审计里不把系统调度记成真人操作。</p>
 */
public final class DataSourceSyncInitiatorResolver {

    private DataSourceSyncInitiatorResolver() {
    }

    /** 从当前上下文取发起人；合成用户（API-Key 主体）刻意留空。 */
    public static TaskInitiator taskInitiatorFromContext() {
        String userId = TenantContext.currentUserId();
        if (userId == null || userId.isEmpty() || isSyntheticUserId(userId)) {
            return TaskInitiator.empty();
        }
        String role = TenantContext.currentRole();
        return new TaskInitiator(userId, role == null ? "" : role);
    }

    /** 合成用户 id 的形态：{@code "system-"} + 全数字。 */
    public static boolean isSyntheticUserId(String id) {
        String prefix = "system-";
        if (id == null || id.length() <= prefix.length() || !id.startsWith(prefix)) {
            return false;
        }
        for (int i = prefix.length(); i < id.length(); i++) {
            char c = id.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
