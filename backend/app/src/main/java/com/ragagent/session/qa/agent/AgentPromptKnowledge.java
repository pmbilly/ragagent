package com.ragagent.session.qa.agent;

import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.RecentDocInfo;
import com.ragagent.agentengine.api.SelectedDocumentInfo;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.FaqEntryPageView;
import com.ragagent.knowledge.api.chunk.FaqEntryView;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.session.qa.knowledge.SessionQaResolution;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * agent 提示词/工具装配的**知识元数据面**：KB 信息与最近文档、FAQ 最近条目
 * （通用文档回落）、@提及文档元数据与 KB 检索能力探测。
 *
 * <p>单库失败回落 ID-only 占位（提示词可用性优先）；临时库（{@code __chat_history__}
 * 等）跳过。</p>
 */
@Component
final class AgentPromptKnowledge {

    private static final Logger log = LoggerFactory.getLogger(AgentPromptKnowledge.class);

    private final SessionQaResolution knowledgeQa;
    private final KnowledgeEntryReadPort entryRead;
    private final ChunkFaqReadPort chunkFaqRead;

    AgentPromptKnowledge(SessionQaResolution knowledgeQa,
                         KnowledgeEntryReadPort entryRead,
                         ChunkFaqReadPort chunkFaqRead) {
        this.knowledgeQa = knowledgeQa;
        this.entryRead = entryRead;
        this.chunkFaqRead = chunkFaqRead;
    }

    /** 检索能力探测结果：vector/keyword 任一开启 → chunks 族；wiki 开启 → wiki 工具范围。 */
    record KbCapabilities(boolean hasVectorKb, List<String> wikiKbIds) {
    }

    KbCapabilities detectCapabilities(SearchTarget.SearchTargets targets) {
        boolean hasVectorKb = false;
        List<String> detectedWikiKbIds = new ArrayList<>();
        if (targets != null) {
            for (var target : targets.list()) {
                String kbId = target.knowledgeBaseId();
                if (kbId == null || kbId.isEmpty()) {
                    continue;
                }
                try {
                    var kb = knowledgeQa.findKnowledgeBase(kbId);
                    if (kb != null && kb.getIndexingStrategy() != null) {
                        if (kb.getIndexingStrategy().vectorEnabled() || kb.getIndexingStrategy().keywordEnabled()) {
                            hasVectorKb = true;
                        }
                        if (kb.getIndexingStrategy().wikiEnabled()) {
                            detectedWikiKbIds.add(kb.getId());
                        }
                    }
                } catch (RuntimeException ignored) {
                    // 该 KB 不可达时跳过
                }
            }
        }
        return new KbCapabilities(hasVectorKb, detectedWikiKbIds);
    }

    private record KbScopes(List<String> kbIds, Map<String, Long> kbTenantMap) {
    }

    private static KbScopes knowledgeBaseScopesForPrompt(QaAgentConfig config) {
        Map<String, Long> tenantMap = config.getSearchTargets() == null
                ? Map.of() : config.getSearchTargets().getKbTenantMap();
        if (config.getKnowledgeBases() != null && !config.getKnowledgeBases().isEmpty()) {
            return new KbScopes(config.getKnowledgeBases(), tenantMap);
        }
        return new KbScopes(config.getSearchTargets() == null
                ? List.of() : config.getSearchTargets().getAllKnowledgeBaseIds(), tenantMap);
    }

    /**
     * 真实 KB 元数据（名称/描述/类型/文档数/最近文档/
     * capabilities）进 system prompt 与 runtime_context。单库失败回落 ID-only 占位；
     * 临时库（__chat_history__ 等）跳过。
     */
    List<KnowledgeBaseInfo> getKnowledgeBaseInfos(QaAgentConfig config) {
        KbScopes scopes = knowledgeBaseScopesForPrompt(config);
        if (scopes.kbIds().isEmpty()) {
            return new ArrayList<>();
        }
        List<KnowledgeBaseInfo> kbInfos = new ArrayList<>();
        for (String kbId : scopes.kbIds()) {
            KnowledgeBaseRowView kb;
            try {
                kb = knowledgeQa.findKnowledgeBase(kbId);
            } catch (RuntimeException e) {
                kb = null;
            }
            if (kb == null) {
                log.warn("Failed to get knowledge base {}, using IDs only for prompt", kbId);
                kbInfos.add(new KnowledgeBaseInfo(kbId, kbId, "document", "", 0,
                        List.of(), List.of()));
                continue;
            }
            // 跳过隐藏/系统托管的知识库（__chat_history__ 等）
            if (kb.isIsTemporary()) {
                log.debug("Skipping temporary knowledge base {} ({}) from prompt", kb.getId(), kb.getName());
                continue;
            }
            int docCount = 0;
            List<RecentDocInfo> recentDocs = new ArrayList<>();
            // FAQ 库：条目列表；否则/失败回落通用 knowledge 列表（completed 过滤，top 10）
            if ("faq".equals(kb.getType())) {
                try {
                    FaqEntryPageView page = chunkFaqRead.listFaqEntries(kbId, 1, 10, null, 0, "", "", "", null);
                    docCount = page.total() > Integer.MAX_VALUE ? Integer.MAX_VALUE
                            : (int) page.total();
                    List<FaqEntryView> entries = page.items();
                    if (entries != null) {
                        for (var entry : entries) {
                            if (recentDocs.size() >= 10) {
                                break;
                            }
                            recentDocs.add(new RecentDocInfo(
                                    entry.chunkId(), entry.knowledgeBaseId(), entry.knowledgeId(),
                                    entry.standardQuestion(), "", "", 0, "faq",
                                    entry.createdAt() == null ? ""
                                            : entry.createdAt().format(DateTimeFormatter.ISO_LOCAL_DATE),
                                    entry.standardQuestion(), entry.similarQuestions(), entry.answers()));
                        }
                    }
                } catch (RuntimeException e) {
                    log.warn("Failed to list FAQ entries for {}", kbId, e);
                }
            }
            // 非 FAQ 或 FAQ 列表为空/失败 → 回落通用 knowledge 列表
            if (!"faq".equals(kb.getType()) || recentDocs.isEmpty()) {
                try {
                    var page = entryRead.listKnowledge(kbId, 1, 10, null, "completed",
                            null, null, false);
                    docCount = (int) Math.max(page.total(), 0);
                    if (page.items() != null) {
                        for (KnowledgeRowView k : page.items()) {
                            if (k == null || recentDocs.size() >= 10) {
                                break;
                            }
                            recentDocs.add(new RecentDocInfo(
                                    "", kb.getId(), nz(k.getId()), nz(k.getTitle()), nz(k.getDescription()),
                                    nz(k.getFileName()), k.getFileSize() == null ? 0 : k.getFileSize(),
                                    nz(k.getFileType()),
                                    k.getCreatedAt() == null ? ""
                                            : k.getCreatedAt().format(DateTimeFormatter.ISO_LOCAL_DATE),
                                    "", null, null));
                        }
                    }
                } catch (RuntimeException e) {
                    log.warn("Failed to list knowledge for {}", kbId, e);
                }
            }
            String kbType = kb.getType() == null || kb.getType().isEmpty() ? "document" : kb.getType();
            kbInfos.add(new KnowledgeBaseInfo(kb.getId(), nz(kb.getName()), kbType,
                    nz(kb.getDescription()), docCount, kbRetrievalCapabilities(kb), recentDocs));
        }
        return kbInfos;
    }

    /** wiki / chunks（vector 或 keyword 开启）。 */
    private static List<String> kbRetrievalCapabilities(KnowledgeBaseRowView kb) {
        List<String> caps = new ArrayList<>(2);
        if (kb.getIndexingStrategy() != null) {
            if (kb.getIndexingStrategy().wikiEnabled()) {
                caps.add("wiki");
            }
            if (kb.getIndexingStrategy().vectorEnabled() || kb.getIndexingStrategy().keywordEnabled()) {
                caps.add("chunks");
            }
        }
        return caps;
    }

    /** @ 提及文档的元数据（缺失逐条跳过）。 */
    List<SelectedDocumentInfo> getSelectedDocumentInfos(QaAgentConfig config) {
        List<String> ids = config.getKnowledgeIds();
        if (ids == null || ids.isEmpty()) {
            return new ArrayList<>();
        }
        List<SelectedDocumentInfo> selectedDocs = new ArrayList<>();
        for (String kid : ids) {
            KnowledgeRowView k;
            try {
                k = entryRead.getKnowledgeByIdOnly(kid);
            } catch (RuntimeException e) {
                k = null;
            }
            if (k == null) {
                log.debug("Selected knowledge {} not found", kid);
                continue;
            }
            selectedDocs.add(new SelectedDocumentInfo(nz(k.getId()),
                    nz(k.getKnowledgeBaseId()), nz(k.getTitle()), nz(k.getFileName()), nz(k.getFileType())));
        }
        return selectedDocs;
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }
}
