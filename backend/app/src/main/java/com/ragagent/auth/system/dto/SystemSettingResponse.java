package com.ragagent.auth.system.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.system.domain.SystemSetting;
import com.ragagent.framework.persistence.IdCodec;
import java.time.OffsetDateTime;
import java.util.List;

/** 系统设置响应：字段名/顺序对齐实体既有 JSON；虚拟行 id 归一为 0。 */
public record SystemSettingResponse(
        String id,
        String key,
        JsonNode value,
        String valueType,
        String category,
        String description,
        boolean isSecret,
        boolean requiresRestart,
        String lastModifiedBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<String> enumOptions,
        String lastModifiedByName) {

    public static SystemSettingResponse from(SystemSetting row) {
        return new SystemSettingResponse(
                row.getId() == null ? "0" : String.valueOf(row.getId()),
                row.getKey(),
                row.getValue(),
                row.getValueType(),
                row.getCategory(),
                row.getDescription(),
                row.isIsSecret(),
                row.isRequiresRestart(),
                IdCodec.format(row.getLastModifiedBy()),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                row.getEnumOptions(),
                row.getLastModifiedByName());
    }
}
