package com.ragagent.datasource.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 数据源创建/更新请求：只暴露业务字段。
 *
 * <p>id / tenantId / 时间戳 / 同步游标等由服务端生成，不接受客户端绑定；
 * {@code config} 是连接器各异的动态 JSON。</p>
 */
public record DataSourceRequest(
        String name,
        String type,
        String knowledgeBaseId,
        JsonNode config,
        String syncSchedule,
        String syncMode,
        String status,
        String conflictStrategy,
        boolean syncDeletions,
        String errorMessage,
        Integer syncLogRetentionDays) {
}
