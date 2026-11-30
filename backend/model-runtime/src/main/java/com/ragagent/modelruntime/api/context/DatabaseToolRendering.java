package com.ragagent.modelruntime.api.context;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * 数据库查询结果的模型面渲染（登记行内持久 ID 后压缩已知文本）。
 */
final class DatabaseToolRendering {

    private DatabaseToolRendering() {
    }

    static String modelDatabaseQueryOutput(SourceRegistry r, List<Map<String, JsonNode>> rows, String fallback) {
        if (rows == null) {
            return r.compactKnownText(fallback);
        }
        for (Map<String, JsonNode> row : rows) {
            for (Map.Entry<String, JsonNode> e : row.entrySet()) {
                if (e.getValue().isTextual()) {
                    r.registerSourceIdByKey(e.getKey(), e.getValue().asText(), true);
                }
            }
        }
        return r.compactKnownText(fallback);
    }

}
