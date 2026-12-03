package com.ragagent.datasource.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.framework.json.ZeroTimes;
import com.ragagent.framework.persistence.IdCodec;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/** 同步日志响应：字段名/顺序对齐实体既有 JSON。 */
public record SyncLogResponse(
        String id,
        String dataSourceId,
        @Schema(type = "string") Long tenantId,
        String status,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        int itemsTotal,
        int itemsCreated,
        int itemsUpdated,
        int itemsDeleted,
        int itemsSkipped,
        int itemsFailed,
        String errorMessage,
        JsonNode result,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    public static SyncLogResponse from(SyncLog log) {
        return new SyncLogResponse(
                IdCodec.format(log.getId()),
                IdCodec.format(log.getDataSourceId()),
                log.getTenantId(),
                log.getStatus(),
                ZeroTimes.orNull(log.getStartedAt()),
                ZeroTimes.orNull(log.getFinishedAt()),
                log.getItemsTotal(),
                log.getItemsCreated(),
                log.getItemsUpdated(),
                log.getItemsDeleted(),
                log.getItemsSkipped(),
                log.getItemsFailed(),
                log.getErrorMessage(),
                log.getResult(),
                ZeroTimes.orNull(log.getCreatedAt()),
                ZeroTimes.orNull(log.getUpdatedAt()));
    }
}
