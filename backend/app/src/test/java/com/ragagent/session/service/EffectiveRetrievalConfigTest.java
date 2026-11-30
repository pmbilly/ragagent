package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentConfigJson;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.session.qa.EffectiveRetrievalConfig;
import com.ragagent.session.rag.ChatManage;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EffectiveRetrievalConfigTest {

    private static final long TENANT = 10001L;
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private static ConversationProperties applicationDefaults() {
        ConversationProperties cfg = new ConversationProperties();
        cfg.setEmbeddingTopK(31);
        cfg.setVectorThreshold(0.21);
        cfg.setKeywordThreshold(0.31);
        cfg.setRerankTopK(32);
        cfg.setRerankThreshold(0.33);
        return cfg;
    }

    private static ObjectNode agent(String json) {
        try {
            return (ObjectNode) MAPPER.readTree(json);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void resolvesApplicationThenTenantThenExplicitAgentFields() {
        TenantConfigLookup tenants = mock(TenantConfigLookup.class);
        when(tenants.retrievalConfig(TENANT)).thenReturn(Map.of(
                "embeddingTopK", 20, "vectorThreshold", 0.4, "keywordThreshold", 0.2,
                "rerankTopK", 20, "rerankThreshold", 0.2, "rerankModelId", "tenant-rerank"));
        ObjectNode agent = agent("{\"embeddingTopK\":10,\"vectorThreshold\":0.0,"
                + "\"keywordThreshold\":0.0,\"rerankTopK\":7,\"rerankThreshold\":-0.25,"
                + "\"rerankModelId\":\"\",\"faqPriorityEnabled\":true,"
                + "\"faqDirectAnswerThreshold\":0.85,\"faqScoreBoost\":1.4}");

        EffectiveRetrievalConfig effective = EffectiveRetrievalConfig.resolve(
                applicationDefaults(), tenants, TENANT, agent);

        assertThat(effective.embeddingTopK()).isEqualTo(10);
        assertThat(effective.vectorThreshold()).isZero();
        assertThat(effective.keywordThreshold()).isZero();
        assertThat(effective.rerankTopK()).isEqualTo(7);
        assertThat(effective.rerankThreshold()).isEqualTo(-0.25);
        assertThat(effective.rerankModelId()).as("空模型 ID 不覆盖租户值").isEqualTo("tenant-rerank");
        assertThat(effective.faqPriorityEnabled()).isTrue();
        assertThat(effective.faqDirectAnswerThreshold()).isEqualTo(0.85);
        assertThat(effective.faqScoreBoost()).isEqualTo(1.4);
    }

    @Test
    void missingAgentFieldsInheritTenantAndRuntimeDefaultsDoNotEraseZero() {
        TenantConfigLookup tenants = mock(TenantConfigLookup.class);
        when(tenants.retrievalConfig(TENANT)).thenReturn(Map.of(
                "embeddingTopK", 20, "vectorThreshold", 0.4, "keywordThreshold", 0.2,
                "rerankTopK", 20, "rerankThreshold", 0.2, "rerankModelId", "tenant-rerank"));
        ObjectNode agent = agent("{\"vectorThreshold\":0.0,\"keywordThreshold\":0.0,"
                + "\"rerankThreshold\":0.0}");

        AgentConfigJson.ensureDefaults(agent);
        EffectiveRetrievalConfig effective = EffectiveRetrievalConfig.resolve(
                applicationDefaults(), tenants, TENANT, agent);

        assertThat(agent.has("embeddingTopK")).as("检索缺省由有效配置链负责").isFalse();
        assertThat(agent.path("vectorThreshold").asDouble()).isZero();
        assertThat(agent.path("keywordThreshold").asDouble()).isZero();
        assertThat(agent.path("rerankThreshold").asDouble()).isZero();
        assertThat(effective.embeddingTopK()).isEqualTo(20);
        assertThat(effective.vectorThreshold()).isZero();
        assertThat(effective.keywordThreshold()).isZero();
        assertThat(effective.rerankTopK()).isEqualTo(20);
        assertThat(effective.rerankThreshold()).isZero();
        assertThat(effective.rerankModelId()).isEqualTo("tenant-rerank");
    }

    @Test
    void invalidTopKAndNegativeRecallThresholdFallBackOneLayer() {
        TenantConfigLookup tenants = mock(TenantConfigLookup.class);
        when(tenants.retrievalConfig(TENANT)).thenReturn(Map.of(
                "embeddingTopK", 20, "vectorThreshold", 0.4, "keywordThreshold", 0.2,
                "rerankTopK", 20, "rerankThreshold", 0.2));
        ObjectNode agent = agent("{\"embeddingTopK\":0,\"vectorThreshold\":-0.1,"
                + "\"keywordThreshold\":-0.2,\"rerankTopK\":-1}");

        EffectiveRetrievalConfig effective = EffectiveRetrievalConfig.resolve(
                applicationDefaults(), tenants, TENANT, agent);

        assertThat(effective.embeddingTopK()).isEqualTo(20);
        assertThat(effective.vectorThreshold()).isEqualTo(0.4);
        assertThat(effective.keywordThreshold()).isEqualTo(0.2);
        assertThat(effective.rerankTopK()).isEqualTo(20);
        assertThat(effective.rerankThreshold()).isEqualTo(0.2);
    }

    @Test
    void appliesAllEffectiveValuesToChatManage() {
        EffectiveRetrievalConfig effective = EffectiveRetrievalConfig.resolve(
                applicationDefaults(), null, 0, agent("{\"faqPriorityEnabled\":true,"
                        + "\"faqDirectAnswerThreshold\":0.9,\"faqScoreBoost\":1.2}"));
        ChatManage cm = new ChatManage();

        effective.applyTo(cm);

        assertThat(cm.getEmbeddingTopK()).isEqualTo(31);
        assertThat(cm.getVectorThreshold()).isEqualTo(0.21);
        assertThat(cm.getKeywordThreshold()).isEqualTo(0.31);
        assertThat(cm.getRerankTopK()).isEqualTo(32);
        assertThat(cm.getRerankThreshold()).isEqualTo(0.33);
        assertThat(cm.getRerankModelId()).isEmpty();
        assertThat(cm.isFaqPriorityEnabled()).isTrue();
        assertThat(cm.getFaqDirectAnswerThreshold()).isEqualTo(0.9);
        assertThat(cm.getFaqScoreBoost()).isEqualTo(1.2);
    }
}
