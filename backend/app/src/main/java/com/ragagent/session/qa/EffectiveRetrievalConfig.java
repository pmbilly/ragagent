package com.ragagent.session.qa;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.session.rag.ChatManage;

/**
 * 一轮问答的有效检索配置：application.yml → 租户 retrievalConfig → Agent 显式字段。
 *
 * <p>覆盖只按字段是否存在且有效判断，不能把数值 0 当作缺省；召回 TopK 仅接受正数。
 * FAQ 三项只属于 Agent 配置，租户检索配置没有这三个字段。</p>
 */
public record EffectiveRetrievalConfig(int embeddingTopK, double vectorThreshold, double keywordThreshold,
        int rerankTopK, double rerankThreshold, String rerankModelId,
        boolean faqPriorityEnabled, double faqDirectAnswerThreshold, double faqScoreBoost) {

    private static final int DEFAULT_EMBEDDING_TOP_K = 30;
    private static final double DEFAULT_VECTOR_THRESHOLD = 0.4;
    private static final double DEFAULT_KEYWORD_THRESHOLD = 0.3;
    private static final int DEFAULT_RERANK_TOP_K = 30;
    private static final double DEFAULT_RERANK_THRESHOLD = 0.3;

    public static EffectiveRetrievalConfig resolve(ConversationProperties application,
            TenantConfigLookup tenants, long tenantId, JsonNode agent) {
        Values values = new Values();
        if (application != null) {
            values.embeddingTopK = positive(application.getEmbeddingTopK(), DEFAULT_EMBEDDING_TOP_K);
            values.vectorThreshold = nonNegative(application.getVectorThreshold(), DEFAULT_VECTOR_THRESHOLD);
            values.keywordThreshold = nonNegative(application.getKeywordThreshold(), DEFAULT_KEYWORD_THRESHOLD);
            values.rerankTopK = positive(application.getRerankTopK(), DEFAULT_RERANK_TOP_K);
            values.rerankThreshold = finite(application.getRerankThreshold(), DEFAULT_RERANK_THRESHOLD);
        }
        if (tenants != null && tenantId > 0) {
            try {
                values.applyRetrieval(JsonMappers.toJsonNode(tenants.retrievalConfig(tenantId)));
            } catch (RuntimeException ignored) {
                // 租户行/配置不可读时沿用上一层，不阻断本轮问答。
            }
        }
        values.applyAgent(agent);
        return values.build();
    }

    public KnowledgeSearchTool.SearchConfig toSearchConfig() {
        return new KnowledgeSearchTool.SearchConfig(embeddingTopK, vectorThreshold, keywordThreshold,
                rerankTopK, rerankThreshold, faqPriorityEnabled, faqDirectAnswerThreshold, faqScoreBoost);
    }

    public void applyTo(ChatManage cm) {
        cm.setEmbeddingTopK(embeddingTopK);
        cm.setVectorThreshold(vectorThreshold);
        cm.setKeywordThreshold(keywordThreshold);
        cm.setRerankTopK(rerankTopK);
        cm.setRerankThreshold(rerankThreshold);
        cm.setRerankModelId(rerankModelId);
        cm.setFaqPriorityEnabled(faqPriorityEnabled);
        cm.setFaqDirectAnswerThreshold(faqDirectAnswerThreshold);
        cm.setFaqScoreBoost(faqScoreBoost);
    }

    private static int positive(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private static double nonNegative(double value, double fallback) {
        return Double.isFinite(value) && value >= 0 ? value : fallback;
    }

    private static double finite(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    private static final class Values {
        private int embeddingTopK = DEFAULT_EMBEDDING_TOP_K;
        private double vectorThreshold = DEFAULT_VECTOR_THRESHOLD;
        private double keywordThreshold = DEFAULT_KEYWORD_THRESHOLD;
        private int rerankTopK = DEFAULT_RERANK_TOP_K;
        private double rerankThreshold = DEFAULT_RERANK_THRESHOLD;
        private String rerankModelId = "";
        private boolean faqPriorityEnabled;
        private double faqDirectAnswerThreshold;
        private double faqScoreBoost;

        void applyRetrieval(JsonNode raw) {
            if (raw == null || !raw.isObject()) {
                return;
            }
            embeddingTopK = positiveField(raw, "embeddingTopK", embeddingTopK);
            vectorThreshold = nonNegativeField(raw, "vectorThreshold", vectorThreshold);
            keywordThreshold = nonNegativeField(raw, "keywordThreshold", keywordThreshold);
            rerankTopK = positiveField(raw, "rerankTopK", rerankTopK);
            rerankThreshold = finiteField(raw, "rerankThreshold", rerankThreshold);
            JsonNode model = raw.get("rerankModelId");
            if (model != null && model.isTextual() && !model.asText().isEmpty()) {
                rerankModelId = model.asText();
            }
        }

        void applyAgent(JsonNode raw) {
            applyRetrieval(raw);
            if (raw == null || !raw.isObject()) {
                return;
            }
            JsonNode enabled = raw.get("faqPriorityEnabled");
            if (enabled != null && enabled.isBoolean()) {
                faqPriorityEnabled = enabled.asBoolean();
            }
            faqDirectAnswerThreshold = nonNegativeField(raw,
                    "faqDirectAnswerThreshold", faqDirectAnswerThreshold);
            faqScoreBoost = nonNegativeField(raw, "faqScoreBoost", faqScoreBoost);
        }

        EffectiveRetrievalConfig build() {
            return new EffectiveRetrievalConfig(embeddingTopK, vectorThreshold, keywordThreshold,
                    rerankTopK, rerankThreshold, rerankModelId,
                    faqPriorityEnabled, faqDirectAnswerThreshold, faqScoreBoost);
        }

        private static int positiveField(JsonNode raw, String field, int current) {
            JsonNode value = raw.get(field);
            return value != null && value.isNumber() && value.canConvertToInt() && value.asInt() > 0
                    ? value.asInt() : current;
        }

        private static double nonNegativeField(JsonNode raw, String field, double current) {
            JsonNode value = raw.get(field);
            return value != null && value.isNumber() && Double.isFinite(value.asDouble())
                    && value.asDouble() >= 0 ? value.asDouble() : current;
        }

        private static double finiteField(JsonNode raw, String field, double current) {
            JsonNode value = raw.get(field);
            return value != null && value.isNumber() && Double.isFinite(value.asDouble())
                    ? value.asDouble() : current;
        }
    }
}
