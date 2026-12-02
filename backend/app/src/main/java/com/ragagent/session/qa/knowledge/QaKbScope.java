package com.ragagent.session.qa.knowledge;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.session.qa.QaRequestAssembler;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code SessionQaResolution} 的**KB 范围簇**：从 agent 配置推导可用知识库集合、
 * KB 与 agent 约束的匹配判定、检索租户推导与调用方读权限判定。
 *
 * <p>依赖只有知识目录端口与 {@code QaScopeSupport} 纯 helper；不持有宿主
 * {@code SessionKnowledgeQaService}（架构规则防宿主回引）。门面对每个搬走成员留一行
 * 薄委托，宿主与同族调用点零改动。</p>
 */
final class QaKbScope {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(QaKbScope.class);

    private final KnowledgeBaseReadPort knowledgeCatalog;
    QaKbScope(KnowledgeBaseReadPort knowledgeCatalog) {
        this.knowledgeCatalog = knowledgeCatalog;
    }

    public List<String> resolveKnowledgeBasesFromAgent(
            AgentLookup.AgentView agent, ObjectNode agentCfg, long sessionTenantId) {
        if (agentCfg == null) {
            return new ArrayList<>();
        }
        String mode = agentCfg.path("kbSelectionMode").asText("");
        switch (mode) {
            case "all" -> {
                // 能力过滤（DeriveKBFilterForAgent）：取 tool 能力面判定，非 wiki/rerank 工具
                // 只要求 vector/keyword。
                List<KnowledgeBaseRowView> allKbs = knowledgeCatalog.listKnowledgeBases(null);
                List<String> kbIds = new ArrayList<>();
                Set<String> kbIdSet = new LinkedHashSet<>();
                int ownSkipped = 0;
                for (KnowledgeBaseRowView kb : allKbs) {
                    if (kbSatisfiesAgentRequirements(kb, agentCfg)) {
                        kbIds.add(kb.getId());
                        kbIdSet.add(kb.getId());
                    } else {
                        ownSkipped++;
                    }
                }
                if (ownSkipped > 0) {
                    log.info("KBSelectionMode=all: tool-capability filter removed {} own KBs", ownSkipped);
                }
                log.info("KBSelectionMode=all: loaded {} knowledge bases (own)", kbIds.size());
                return kbIds;
            }
            case "selected" -> {
                List<String> configured = QaScopeSupport.stringListOf(agentCfg.get("knowledgeBases"));
                log.info("KBSelectionMode=selected: using {} configured knowledge bases", configured.size());
                return configured;
            }
            case "none" -> {
                log.info("KBSelectionMode=none: no knowledge bases configured");
                return new ArrayList<>();
            }
            default -> {
                List<String> configured = QaScopeSupport.stringListOf(agentCfg.get("knowledgeBases"));
                if (!configured.isEmpty()) {
                    log.info("KBSelectionMode not set: using {} configured knowledge bases", configured.size());
                }
                return configured;
            }
        }
    }
    static boolean kbSatisfiesAgentRequirements(KnowledgeBaseRowView kb, ObjectNode agentCfg) {
        if (kb == null) {
            return false;
        }
        var st = kb.getIndexingStrategy();
        return st.vectorEnabled() || st.keywordEnabled() || st.wikiEnabled();
    }
    public long resolveRetrievalTenantId(QaRequestAssembler.QaRequest req) {
        long retrievalTenantId = req.session.getTenantId();
        if (req.agentRow != null && req.agentRow.tenantId() != null && req.agentRow.tenantId() != 0) {
            retrievalTenantId = req.agentRow.tenantId();
            log.info("Using agent tenant {} for retrieval scope", retrievalTenantId);
        } else {
            Long ctxTenant = TenantContext.currentTenantId();
            if (ctxTenant != null && ctxTenant != 0) {
                retrievalTenantId = ctxTenant;
            }
        }
        return retrievalTenantId;
    }
    boolean callerCanReadKb(String kbId, long ownerTenantId, long retrievalTenantId) {
        // ① API-key 作用域——**拒绝**路径：KB 受限的 Key 指向白名单外 ⇒ 不可读。
        TenantAPIKeyScope scope =
                APIKeyScopeContext.current();
        if (scope != null && scope.isKnowledgeBaseRestricted()
                && !scope.allowsKnowledgeBases(java.util.List.of(kbId))) {
            return false;
        }
        // ② 租户判定（空间分享裁撤：跨租户共享授权链不再使用，仅本租户可读）。
        return QaScopeSupport.kbReadableByCaller(retrievalTenantId, ownerTenantId, () -> false);
    }
}
