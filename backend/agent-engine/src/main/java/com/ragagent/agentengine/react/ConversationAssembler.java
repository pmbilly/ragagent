package com.ragagent.agentengine.react;

import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.RecentDocInfo;
import com.ragagent.agentengine.api.SelectedDocumentInfo;
import com.ragagent.agentengine.api.Skill;
import com.ragagent.agentengine.context.HistoryRetrievalRedactor;
import com.ragagent.agentengine.context.RuntimeContextBlock;
import com.ragagent.agentengine.prompt.AgentPrompts;
import com.ragagent.agentengine.prompt.PinnedMCPServiceInfo;
import com.ragagent.agentengine.prompt.SystemPromptSection;
import com.ragagent.agentengine.skill.PinnedSkillInfo;
import com.ragagent.agentengine.skill.PinnedSkillInstructions;
import com.ragagent.agentengine.skill.SkillDisclosure;
import com.ragagent.agentengine.skill.SkillDisclosureLevels;
import com.ragagent.framework.text.RequestLanguages;
import com.ragagent.modelruntime.api.ChatMessage;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 会话装配协作者（原 {@code PromptAssembly}）：把"这次要发给模型的消息"组装出来——
 * runtime_context / must_use 注入块、用户轮内容渲染、历史消息与 KB 工具结果净化，
 * 以及系统提示词（**段选择委托 {@link AgentPrompts} 的段表**，本类只负责取出并拼接）。
 *
 * <p>持有 {@link AgentEngine} 回引以访问引擎绑定面（知识库/文档/MCP/技能）；
 * 本类不得独立实例化。</p>
 *
 * <p>更名理由：本类的主要职责是 messages 数组的装配，系统提示词文本的"选段"已经
 * 归段表（F5b-1），"怎么拼"归 L1 {@code PromptComposer}（F5a）。</p>
 */
final class ConversationAssembler {

    private static final Logger log = LoggerFactory.getLogger(ConversationAssembler.class);

    private final AgentEngine engine;

    /** pinned 技能正文的每轮缓存（引擎每轮新建 → 天然每轮失效）。 */
    private List<PinnedSkillInstructions> pinnedSkillInstructions;

    ConversationAssembler(AgentEngine engine) {
        this.engine = engine;
    }

    static String indentLines(String s, String indent) {
        return RuntimeContextBlock.indentLines(s, indent);
    }

    static String escapeXMLAttr(String s) {
        return RuntimeContextBlock.escapeXMLAttr(s);
    }

    static String currentTimeText() {
        return RuntimeContextBlock.currentTimeText();
    }

    static String buildRuntimeContextBlock(String sessionId, List<KnowledgeBaseInfo> kbs,
            List<SelectedDocumentInfo> docs) {
        return RuntimeContextBlock.buildRuntimeContextBlock(sessionId, kbs, docs);
    }

    static String buildMustUseBlock(List<PinnedMCPServiceInfo> mcpServices,
            List<PinnedSkillInfo> skills, List<String> injectedSkillNames) {
        return RuntimeContextBlock.buildMustUseBlock(mcpServices, skills, injectedSkillNames);
    }

    static String sanitizeMustUseField(String s) {
        return RuntimeContextBlock.sanitizeMustUseField(s);
    }

    static String mcpToolNamePrefix(PinnedMCPServiceInfo svc) {
        return RuntimeContextBlock.mcpToolNamePrefix(svc);
    }

    static String commonStringPrefix(String a, String b) {
        return RuntimeContextBlock.commonStringPrefix(a, b);
    }

    static String firstNonEmptyAgent(String... values) {
        return RuntimeContextBlock.firstNonEmptyAgent(values);
    }

    static String composeUserTurnContent(List<String> parts) {
        return RuntimeContextBlock.composeUserTurnContent(parts);
    }

    static List<ChatMessage> redactHistoryKBResults(List<ChatMessage> llmContext) {
        return HistoryRetrievalRedactor.redactHistoryKBResults(llmContext);
    }

    static List<PinnedSkillInstructions> resolvePinnedSkillInstructions(
            SkillDisclosureLevels manager, List<PinnedSkillInfo> pinned) {
        return SkillDisclosure.resolvePinnedSkillInstructions(manager, pinned);
    }

    AgentPrompts.BuildSystemPromptOptions systemPromptOptions() {
        AgentPrompts.BuildSystemPromptOptions opts = new AgentPrompts.BuildSystemPromptOptions()
                .setLanguage(RequestLanguages.languageNameFromContext())
                .setConfig(engine.appConfig)
                .setMemoryPrompt(engine.memoryPrompt)
                .setProtocolPrompt(engine.modelContext.protocolPrompt());
        List<Skill.SkillMetadata> allMetadata = engine.skillsManager != null && engine.skillsManager.isEnabled()
                ? engine.skillsManager.getAllMetadata() : null;
        if (engine.toolRegistry != null) {
            opts.setSelectedTools(engine.toolRegistry.listTools());
            opts.setSkillsMetadata(SkillDisclosure.toAgentSkillMetadata(allMetadata));
        } else {
            opts.setSkillsMetadata(SkillDisclosure.toAgentSkillMetadata(allMetadata));
        }
        opts.setPinnedSkillInstructions(pinnedSkillInstructions());
        return opts;
    }

    /**
     * 本轮点名技能的正文：读不到就不注入（该技能改走 read_file 按需读取），
     * 不让技能读取失败拖垮整轮对话。
     */
    private List<PinnedSkillInstructions> pinnedSkillInstructions() {
        if (pinnedSkillInstructions == null) {
            pinnedSkillInstructions = SkillDisclosure.resolvePinnedSkillInstructions(engine.skillsManager, engine.pinnedSkills);
        }
        return pinnedSkillInstructions;
    }

    /**
     * pinned 技能正文解析（静态便于单测）：技能关着或读不到就不注入该条
     * （该技能改走 read_file 按需读取），不让技能读取失败拖垮整轮对话。
     */
    String buildSystemPrompt() {
        List<SystemPromptSection> sections = AgentPrompts.buildSystemPromptSections(
                engine.knowledgeBasesInfo, engine.config != null && engine.config.isWebSearchEnabled(),
                systemPromptOptions(), LocalDate.now(), engine.systemPromptTemplate);
        for (SystemPromptSection section : sections) {
            log.debug("[Agent][Prompt] section={} bytes={}", section.name(),
                    section.content() == null ? 0 : section.content().length());
        }
        return AgentPrompts.renderSystemPromptSections(sections);
    }

    /**
     * 当前 LLM 调用的 user-turn 载荷。
     * 只被执行入口与 finalize 路径使用；不进 rendered_content / 历史。
     */
    String renderUserTurnContent(String sessionId, String query) {
        registerRuntimeReferences();
        String runtimeCtx = buildRuntimeContextBlock(sessionId, engine.knowledgeBasesInfo, engine.selectedDocs);
        runtimeCtx = engine.modelContext.compactKnownText(runtimeCtx);
        String mustUse = buildMustUseBlock(engine.pinnedMCPServices, engine.pinnedSkills,
                pinnedSkillInstructions().stream().map(PinnedSkillInstructions::name).toList());
        return composeUserTurnContent(List.of(runtimeCtx, mustUse, query));
    }

    /** 绑定 KB / 钉住文档 / 近期 chunk 注册成请求内句柄。 */
    void registerRuntimeReferences() {
        if (engine.knowledgeBasesInfo != null) {
            for (KnowledgeBaseInfo kb : engine.knowledgeBasesInfo) {
                if (kb == null) {
                    continue;
                }
                engine.modelContext.registerKnowledgeBase(kb.id());
                if (kb.recentDocs() == null) {
                    continue;
                }
                for (RecentDocInfo doc : kb.recentDocs()) {
                    engine.modelContext.registerDocument(doc.knowledgeId());
                    if (doc.chunkId() != null && !doc.chunkId().isEmpty()) {
                        String title = doc.title();
                        if (title == null || title.isEmpty()) {
                            title = doc.fileName();
                        }
                        engine.modelContext.registerContextChunk(doc.chunkId(), doc.knowledgeId(),
                                firstNonEmptyAgent(doc.knowledgeBaseId(), kb.id()), title, 0, doc.type());
                    }
                }
            }
        }
        if (engine.selectedDocs != null) {
            for (SelectedDocumentInfo doc : engine.selectedDocs) {
                if (doc == null) {
                    continue;
                }
                engine.modelContext.registerDocument(doc.knowledgeId());
                engine.modelContext.registerKnowledgeBase(doc.knowledgeBaseId());
            }
        }
    }

    /** 消息数组 + LLM 上下文。 */
    List<ChatMessage> buildMessagesWithLLMContext(String systemPrompt, String currentQuery,
            String sessionId, List<ChatMessage> llmContext, List<String> imageURLs) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt));

        if (llmContext != null && !llmContext.isEmpty()) {
            List<ChatMessage> sanitized;
            if (engine.config.isRetainRetrievalHistory()) {
                sanitized = llmContext;
                log.info("Retaining full retrieval history in context (RetainRetrievalHistory=true)");
            } else {
                // KB 被改过/切过时防止 LLM 复用过期检索数据。
                sanitized = redactHistoryKBResults(llmContext);
                log.info("Added {} history messages to context (KB tool results redacted)", llmContext.size());
            }
            for (ChatMessage msg : sanitized) {
                if ("system".equals(msg.getRole())) {
                    continue;
                }
                if ("user".equals(msg.getRole()) || "assistant".equals(msg.getRole())
                        || "tool".equals(msg.getRole())) {
                    messages.add(msg);
                }
            }
        }

        // 当前用户消息走 finalize 同款注册路径——直接调 buildRuntimeContextBlock 会把
        // 持久 KB/文档 ID 塞进首个请求，而请求内 source registry 还没见过它们。
        ChatMessage userMsg = new ChatMessage("user", renderUserTurnContent(sessionId, currentQuery));
        userMsg.setImages(imageURLs);
        messages.add(userMsg);

        return messages;
    }
}
