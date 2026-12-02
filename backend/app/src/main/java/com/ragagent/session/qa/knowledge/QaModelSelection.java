package com.ragagent.session.qa.knowledge;

import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.qa.QaRequestAssembler;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code SessionQaResolution} 的**模型选择簇**：按请求/知识库/会话推导 chat 模型 id
 * （findModel/selectChatModelId 内部实现）与 KB 查找（findKb/findKnowledgeBase）。
 *
 * <p>依赖只有两个窄端口（模型目录 + 知识目录）与 {@code QaScopeSupport} 纯 helper；
 * 不持有宿主 {@code SessionKnowledgeQaService}（架构规则防宿主回引）。门面对**每个搬走的成员**留一行
 * 薄委托，宿主与同族剩余成员的调用点零改动。</p>
 */
final class QaModelSelection {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(QaModelSelection.class);

    private final ModelCatalogReader modelCatalog;
    private final KnowledgeEntryReadPort entryRead;
    private final KnowledgeBaseReadPort kbRead;

    QaModelSelection(ModelCatalogReader modelCatalog, KnowledgeEntryReadPort entryRead,
                     KnowledgeBaseReadPort kbRead) {
        this.modelCatalog = modelCatalog;
        this.entryRead = entryRead;
        this.kbRead = kbRead;
    }

    public String resolveChatModelId(QaRequestAssembler.QaRequest req, List<String> knowledgeBaseIds,
            List<String> knowledgeIds) {
        String summaryModelId = req.summaryModelId == null ? "" : req.summaryModelId.trim();
        String configuredAgentModelId = "";
        if (req.agentConfig != null) {
            configuredAgentModelId = req.agentConfig.path("modelId").asText("").trim();
            if (configuredAgentModelId.isEmpty()
                    && !"builtin-wiki-fixer".equals(req.agentRow.id())) {
                throw new RuntimeException("chat model is not configured: please set model_id on agent "
                        + req.agentRow.id());
            }
            if (!configuredAgentModelId.isEmpty()) {
                ModelRowView model = findModel(configuredAgentModelId);
                if (model == null || !"KnowledgeQA".equals(model.type())) {
                    throw new RuntimeException("configured chat model " + configuredAgentModelId
                            + " is unavailable for agent " + req.agentRow.id());
                }
            }
        }
        if (!summaryModelId.isEmpty()) {
            ModelRowView model = findModel(summaryModelId);
            if (model != null && "KnowledgeQA".equals(model.type())) {
                log.info("Using request's summary model override: {}", summaryModelId);
                return summaryModelId;
            }
            log.warn("Request provided invalid summary model ID {}, falling back", summaryModelId);
        }
        if (!configuredAgentModelId.isEmpty()) {
            log.info("Using custom agent's model_id: {}", configuredAgentModelId);
            return configuredAgentModelId;
        }
        return selectChatModelId(req.session, knowledgeBaseIds, knowledgeIds);
    }
    ModelRowView findModel(String id) {
        try {
            return modelCatalog.findModel(id);
        } catch (RuntimeException e) {
            return null;
        }
    }
    String selectChatModelId(Session session, List<String> knowledgeBaseIds, List<String> knowledgeIds) {
        List<String> kbIds = new ArrayList<>(knowledgeBaseIds);
        if (kbIds.isEmpty() && !knowledgeIds.isEmpty()) {
            long tenantId = QaScopeSupport.requireTenantId();
            try {
                List<KnowledgeRowView> knowledgeList = entryRead.getKnowledgeBatchWithSharedAccess(
                        tenantId, knowledgeIds);
                Set<String> kbIdSet = new LinkedHashSet<>();
                for (KnowledgeRowView k : knowledgeList) {
                    if (k != null && k.getKnowledgeBaseId() != null && !k.getKnowledgeBaseId().isEmpty()) {
                        kbIdSet.add(k.getKnowledgeBaseId());
                    }
                }
                kbIds.addAll(kbIdSet);
                log.info("Derived {} knowledge base IDs from {} knowledge IDs for model selection",
                        kbIds.size(), knowledgeIds.size());
            } catch (RuntimeException e) {
                log.warn("Failed to get knowledge batch for model selection", e);
            }
        }
        if (!kbIds.isEmpty()) {
            for (String kbId : kbIds) {
                KnowledgeBaseRowView kb = findKb(kbId);
                if (kb != null && kb.getSummaryModelId() != null && !kb.getSummaryModelId().isEmpty()) {
                    ModelRowView model = findModel(kb.getSummaryModelId());
                    if (model != null && "remote".equals(model.source())) {
                        log.info("Using Remote summary model from knowledge base");
                        return kb.getSummaryModelId();
                    }
                }
            }
            KnowledgeBaseRowView kb = findKb(kbIds.get(0));
            if (kb == null) {
                throw new RuntimeException("failed to get knowledge base " + kbIds.get(0) + ": record not found");
            }
            if (kb.getSummaryModelId() != null && !kb.getSummaryModelId().isEmpty()) {
                log.info("Using summary model from first knowledge base {}: {}", kbIds.get(0), kb.getSummaryModelId());
                return kb.getSummaryModelId();
            }
        }
        List<ModelRowView> models = modelCatalog.listModels();
        for (ModelRowView model : models) {
            if (model != null && "KnowledgeQA".equals(model.type())) {
                log.info("Using first available KnowledgeQA model: {}", model.id());
                return model.id();
            }
        }
        throw new RuntimeException("no chat model ID available: no knowledge bases configured and no available models");
    }
    public KnowledgeBaseRowView findKnowledgeBase(String kbId) {
        return findKb(kbId);
    }
    KnowledgeBaseRowView findKb(String kbId) {
        try {
            return kbRead.getAllTenantById(kbId);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
