package com.ragagent.session.qa.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentengine.api.PromptSource;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.qa.QaRequestAssembler;
import com.ragagent.session.rag.ChatManage;
import java.io.InputStream;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 知识库/模型/租户解析协作者:mention 与 tag 范围收敛到 agent 授权面、chat 模型选择、
 * 检索租户判定、搜索目标视图构建与自定义 agent 提示词解析。
 *
 * <p>只持有已装配的簇协作者（簇内依赖窄端口），不持有宿主
 * {@code SessionKnowledgeQaService}（架构规则防宿主回引）；可独立实例化做窄装配测试。</p>
 */
@Component
public final class SessionQaResolution {


    private static final ObjectMapper JSON = JsonMappers.lenient();

    /** agent 覆盖簇。 */
    private final QaSearchTargets searchTargets;

    public List<SessionKnowledgeQaService.SearchTargetView> buildSearchTargets(long tenantId, List<String> knowledgeBaseIds, List<String> knowledgeIds, List<QaRequestAssembler.TagScope> tagScopes) {
        return searchTargets.buildSearchTargets(tenantId, knowledgeBaseIds, knowledgeIds, tagScopes);
    }

    /** agent 覆盖簇。 */
    private final QaChatManageOverrides chatOverrides;

    void applyAgentOverridesToChatManage(QaRequestAssembler.QaRequest req, ChatManage cm) {
        chatOverrides.applyAgentOverridesToChatManage(req, cm);
    }

    Prompts resolveCustomAgentPrompts(ObjectNode c) {
        return chatOverrides.resolveCustomAgentPrompts(c);
    }

    /** mention/tag 收敛簇。 */
    private final QaMentionTagScope mentionTagScope;

    public SessionKnowledgeQaService.KnowledgeResolution resolveKnowledgeBases(QaRequestAssembler.QaRequest req) {
        return mentionTagScope.resolveKnowledgeBases(req);
    }

    /**
     * 把 @mention 的 KB/知识收窄到共享 agent 的允许范围——允许集为空则**全部拦下**；
     * 知识按其所属 KB 是否在允许集内判定（批量取按 **agent 的租户**查）。
     */
    public MentionScope restrictMentionsToAgentScope(AgentLookup.AgentView agent, ObjectNode agentCfg, long sessionTenantId, List<String> kbIds, List<String> knowledgeIds) {
        return mentionTagScope.restrictMentionsToAgentScope(agent, agentCfg, sessionTenantId, kbIds, knowledgeIds);
    }

    /** 按允许 KB 集过滤 tag 范围；空输入返回空列表。 */
    public List<QaRequestAssembler.TagScope> restrictTagScopesToAgentScope(AgentLookup.AgentView agent, ObjectNode agentCfg, long sessionTenantId, List<QaRequestAssembler.TagScope> tagScopes) {
        return mentionTagScope.restrictTagScopesToAgentScope(agent, agentCfg, sessionTenantId, tagScopes);
    }

    /** KB 范围簇。 */
    private final QaKbScope kbScope;

    /** 按 agent 配置的 kbSelectionMode 解析允许 KB 集（all 模式做工具能力过滤）。 */
    public List<String> resolveKnowledgeBasesFromAgent(AgentLookup.AgentView agent, ObjectNode agentCfg, long sessionTenantId) {
        return kbScope.resolveKnowledgeBasesFromAgent(agent, agentCfg, sessionTenantId);
    }

    static boolean kbSatisfiesAgentRequirements(KnowledgeBaseRowView kb, ObjectNode agentCfg) {
        return QaKbScope.kbSatisfiesAgentRequirements(kb, agentCfg);
    }

    public long resolveRetrievalTenantId(QaRequestAssembler.QaRequest req) {
        return kbScope.resolveRetrievalTenantId(req);
    }

    /** 作用域能否读该 KB：① API-key 作用域（拒绝路径）→ ② 仅本租户可读。 */
    boolean callerCanReadKb(String kbId, long ownerTenantId, long retrievalTenantId) {
        return kbScope.callerCanReadKb(kbId, ownerTenantId, retrievalTenantId);
    }

    /** 模型选择簇。 */
    private final QaModelSelection modelSelection;

    public String resolveChatModelId(QaRequestAssembler.QaRequest req, List<String> knowledgeBaseIds, List<String> knowledgeIds) {
        return modelSelection.resolveChatModelId(req, knowledgeBaseIds, knowledgeIds);
    }

    ModelRowView findModel(String id) {
        return modelSelection.findModel(id);
    }

    String selectChatModelId(Session session, List<String> knowledgeBaseIds, List<String> knowledgeIds) {
        return modelSelection.selectChatModelId(session, knowledgeBaseIds, knowledgeIds);
    }

    public KnowledgeBaseRowView findKnowledgeBase(String kbId) {
        return modelSelection.findKnowledgeBase(kbId);
    }

    KnowledgeBaseRowView findKb(String kbId) {
        return modelSelection.findKb(kbId);
    }

    /** mention 解析结果(agent 授权面收敛后)。 */
    public record MentionScope(List<String> kbIds, List<String> knowledgeIds) {}

    SessionQaResolution(ModelCatalogReader modelCatalog, KnowledgeEntryReadPort entryRead,
                        KnowledgeBaseReadPort kbRead) {
        this.modelSelection = new QaModelSelection(modelCatalog, entryRead, kbRead);
        this.kbScope = new QaKbScope(kbRead);
        this.mentionTagScope = new QaMentionTagScope(entryRead, this.kbScope);
        this.chatOverrides = new QaChatManageOverrides();
        this.searchTargets = new QaSearchTargets(entryRead, kbRead, this.kbScope);
    }

    /** {@link #resolveCustomAgentPrompts} 的返回：system / context 两段提示词。 */
    record Prompts(String system, String context) {}

    /**
     * agent 是否为 agent-chat 模式：{@code agentMode == "smart-reasoning"}。
     *
     * <p>⚠️ 前端/内置/IM 写的都是 {@code smart-reasoning}，判别取值不要改——
     * 写错会让 agent-chat 被误判进 RAG 快答分支。</p>
     */
    public static boolean isAgentMode(JsonNode c) {
        return "smart-reasoning".equals(c.path("agentMode").asText(""));
    }

    static String templateContentByIdAndFile(String id, String file) {
        try (InputStream in = PromptSource.open(file)) {
            if (in == null) {
                return null;
            }
            Object raw = new org.yaml.snakeyaml.Yaml().load(in);
            JsonNode root = JSON.valueToTree(raw);
            JsonNode list = root.get("templates");
            if (list == null || !list.isArray()) {
                return null;
            }
            for (JsonNode t : list) {
                if (id.equals(t.path("id").asText(""))) {
                    return t.path("content").asText("");
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
