package com.ragagent.datasource.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;

/** outbox 里的数据源同步任务（业务载荷 + 超时）。 */
record DataSourceQueuedTask(String payload, long timeoutMillis, String taskId) {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize datasource task", e);
        }
    }

    static DataSourceQueuedTask fromJson(String json) {
        try {
            return MAPPER.readValue(json, DataSourceQueuedTask.class);
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse datasource task", e);
        }
    }
}
