package com.ragagent.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.retrieval.spi.RetrievalDriverRef;
import com.ragagent.retrieval.spi.RetrievalTuning;
import com.ragagent.retrieval.spi.TenantRetrievalSettings;
import java.util.ArrayList;
import java.util.List;

/** 检索 SPI 的租户设置 adapter：解释 jsonb 存储形状，输出强类型值。 */
public class RetrievalTenantSettingsAdapter implements TenantRetrievalSettings {

    private final TenantConfigLookup lookup;

    public RetrievalTenantSettingsAdapter(TenantConfigLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public List<RetrievalDriverRef> effectiveEngines(long tenantId) {
        JsonNode node = JsonMappers.toJsonNode(lookup.retrieverEngines(tenantId));
        if (node == null || !node.has("engines") || !node.get("engines").isArray()
                || node.get("engines").isEmpty()) {
            return List.of();
        }
        List<RetrievalDriverRef> out = new ArrayList<>();
        for (JsonNode n : node.get("engines")) {
            out.add(new RetrievalDriverRef(
                    n.path("retriever_type").asText(""),
                    n.path("retriever_engine_type").asText("")));
        }
        return out;
    }

    @Override
    public RetrievalTuning tuning(long tenantId) {
        JsonNode node = JsonMappers.toJsonNode(lookup.retrievalConfig(tenantId));
        if (node == null) {
            return RetrievalTuning.DEFAULTS;
        }
        return new RetrievalTuning(
                node.path("rrfK").asInt(0),
                node.path("rrfVectorWeight").asDouble(0),
                node.path("rrfKeywordWeight").asDouble(0));
    }
}
