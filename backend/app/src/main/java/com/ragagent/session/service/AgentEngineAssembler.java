package com.ragagent.session.service;

import com.ragagent.agentengine.api.AgentEngineFactory;
import com.ragagent.agentengine.api.AgentEngineHandle;
import com.ragagent.agentengine.api.AgentEngineRequest;
import com.ragagent.agentengine.api.AgentRunSpec;
import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agentengine.api.ImageDescriberFunc;
import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.SelectedDocumentInfo;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool;
import com.ragagent.agenttools.web.WebFetchTool;
import com.ragagent.agenttools.web.WebSearchTool;
import com.ragagent.agenttools.wiki.WikiRouteResolver;
import com.ragagent.agenttools.wiki.WikiScope;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.memory.api.MemoryAccess;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.session.service.tool.AgentToolBackends;
import com.ragagent.session.support.SessionOwnerIds;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@code SessionAgentQaService} 的**引擎/工具装配簇**（c 刀 3）：创建 agent 引擎（LLM/记忆/审批门/
 * 工件收集器接线），把 MCP 工具、知识库/文档信息、网页文件、内建工具注册进 {@code ToolRegistry}。
 *
 * <p>知识元数据（KB 信息/最近文档/提及文档/能力探测）在 {@link AgentPromptKnowledge}，
 * 网页文件请求级构造在 {@link AgentWebPagesFactory}。边界按调用点定：
 * {@code chatModel}/{@code rerankModel}（{@code agentQA} 解析后作参数传入）不随本簇走（口径）。</p>
 */
@Component
final class AgentEngineAssembler {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AgentEngineAssembler.class);

    private final MemoryAccess memoryService;
    private final AgentToolBackends toolBackends;
    private final AgentPromptKnowledge promptKnowledge;
    private final AgentWebPagesFactory webPagesFactory;
    private final AgentEngineFactory engineFactory;
    private final VlmDescriberWiring vlmDescriberWiring;

    AgentEngineAssembler(MemoryAccess memoryService, AgentToolBackends toolBackends,
            AgentPromptKnowledge promptKnowledge, AgentWebPagesFactory webPagesFactory,
            AgentEngineFactory engineFactory, VlmDescriberWiring vlmDescriberWiring) {
        this.memoryService = memoryService;
        this.toolBackends = toolBackends;
        this.promptKnowledge = promptKnowledge;
        this.webPagesFactory = webPagesFactory;
        this.engineFactory = engineFactory;
        this.vlmDescriberWiring = vlmDescriberWiring;
    }

    AgentEngineHandle createAgentEngine(QaAgentConfig config, LlmChatClient chatModel,
            Reranker rerankModel, EventBusInterface eventBus, String sessionId, String assistantMessageId) {
        log.info("Creating agent engine with custom EventBusInterface");

        // 1. Validate config（ValidateConfig）
        if (config.getMaxIterations() < 0) {
            config.setMaxIterations(AgentRunSpec.UNLIMITED_MAX_ITERATIONS);
        } else if (config.getMaxIterations() == 0) {
            config.setMaxIterations(5);
        } else if (config.getMaxIterations() > SessionAgentQaService.MAX_ITERATIONS) {
            throw new RuntimeException(
                    "invalid agent config: max iterations too high: " + config.getMaxIterations() + " (max " + SessionAgentQaService.MAX_ITERATIONS + ")");
        }
        if (chatModel == null) {
            throw new RuntimeException("chat model is nil after initialization");
        }

        // 2. 外部工具（域侧构建；注册表/内置工具/MCP/技能装配由 agent-engine 的工厂完成）
        ToolPlan plan = planTools(config);
        List<AgentTool> tools = new ArrayList<>(buildTools(config, plan, rerankModel, sessionId));
        wireWebPageFiles(tools, config, sessionId, assistantMessageId);

        // 3. Resolve KB / selected doc metadata（resolveKBAndDocInfos；失败回落 IDs-only）
        List<KnowledgeBaseInfo> kbInfos = promptKnowledge.getKnowledgeBaseInfos(config);
        List<SelectedDocumentInfo> selectedDocs = promptKnowledge.getSelectedDocumentInfos(config);

        // 4. System prompt template
        String systemPromptTemplate = "";
        if (config.useCustomSystemPrompt() || !config.getSystemPrompt().isEmpty()) {
            // 自定义模板即终选模板
            systemPromptTemplate = config.getSystemPrompt();
        }

        // 5. 工具图片 VLM 描述器（取到 VLM 模型则注入；失败只记警告继续）
        ImageDescriberFunc imageDescriber = null;
        if (!config.getVlmModelId().isEmpty()) {
            try {
                imageDescriber = vlmDescriberWiring.create(config.getVlmModelId());
                log.info("VLM image describer set for tool result analysis (model: {})",
                        config.getVlmModelId());
            } catch (RuntimeException e) {
                log.warn("Failed to load VLM model {} for tool image fallback", config.getVlmModelId(), e);
            }
        }

        // 6. 交给 agent-engine 的工厂装配，返回契约句柄
        AgentEngineRequest request = new AgentEngineRequest(config, sessionId, assistantMessageId,
                kbInfos, selectedDocs, systemPromptTemplate, plan.allowedToolNames(), config.isSkillsEnabled(),
                config.getAllowedSkills(), TenantContext.currentTenantId(), config.getMcpSelectionMode(),
                config.getMcpServices(), config.getMcpAuthWaitTimeout(),
                config.getPinnedMcpServiceIds(), config.getPinnedSkillNames(),
                imageDescriber, tools);
        return engineFactory.create(request, chatModel, eventBus);
    }

    private void wireWebPageFiles(List<AgentTool> tools, QaAgentConfig config,
            String sessionId, String assistantMessageId) {
        if (config == null || !config.isWebSearchEnabled()) {
            return;
        }
        WebFetchTool fetch = null;
        WebSearchTool search = null;
        for (AgentTool tool : tools) {
            if (tool instanceof WebFetchTool f) {
                fetch = f;
            } else if (tool instanceof WebSearchTool s) {
                search = s;
            }
        }
        if (fetch == null) {
            return;
        }
        // web_search 是**另一次**工具查找，与 fetch 是两个实例
        if (search != null) {
            search.withPageReader(fetch);
        }
        // handler 已把会话存储钉到 owner 租户（租户取自 TenantContext）
        Long ctxTenant = TenantContext.currentTenantId();
        long tenantId = ctxTenant == null ? 0L : ctxTenant;
        if (tenantId == 0 || sessionId == null || sessionId.isEmpty()
                || assistantMessageId == null || assistantMessageId.isEmpty()) {
            return;
        }
        // 生产存储接缝（web 抓取页快照的存取 + 资源目录绑定）
        AgentWebPages pages = webPagesFactory.create(tenantId,
                SessionOwnerIds.currentSessionOwnerId(), sessionId, assistantMessageId);
        fetch.withPageSource(pages);
    }

    /** 允许工具名 + wiki 装配上下文（KB/wiki/沙箱门控裁剪在此完成）。 */
    private record ToolPlan(List<String> allowedToolNames, List<WikiScope> wikiScopes,
                            List<String> wikiKbIds, WikiRouteResolver wikiRoutes) {
    }

    /** 工具注册面；工具集与硬门控逐条保留。 */
    private ToolPlan planTools(QaAgentConfig config) {
        List<String> allowedTools = new ArrayList<>(config.getAllowedTools().isEmpty()
                ? ToolDefinitions.defaultAllowedTools()
                : config.getAllowedTools());

        // Capability detection from SearchTargets
        AgentPromptKnowledge.KbCapabilities caps =
                promptKnowledge.detectCapabilities(config.getSearchTargets());
        boolean hasVectorKb = caps.hasVectorKb();
        List<String> detectedWikiKbIds = caps.wikiKbIds();
        // dedup → 由 SearchTargets 解析出带 doc/tag 窄化的 scope → **再用 scope
        // 重建 KB 清单**。hasWikiKb 必须看窄化后的结果：畸形空 target 不会变成整库授权，
        // 因而该 KB 也不该挂 wiki 工具。
        List<WikiScope> wikiScopes = detectedWikiKbIds.isEmpty()
                ? List.of()
                : WikiScope.newWikiScopesFromSearchTargets(config.getSearchTargets(), detectedWikiKbIds);
        List<String> wikiKbIds = new ArrayList<>();
        for (WikiScope scope : wikiScopes) {
            wikiKbIds.add(scope.knowledgeBaseId());
        }
        boolean hasWikiKb = !wikiKbIds.isEmpty();
        // 一个引擎一个 WikiRouteResolver，wiki 十件共享（search 见过的 slug
        // 会偏置 read_page 的查找序）
        WikiRouteResolver wikiRoutes = new WikiRouteResolver();
        boolean hasKnowledge = !config.getKnowledgeBases().isEmpty() || !config.getKnowledgeIds().isEmpty()
                || (config.getSearchTargets() != null
                        && SearchTarget.SearchTargets
                                .hasKnowledgeRetrievalScope(config.getSearchTargets(), List.of(), List.of()));

        // KB 工具过滤
        if (!hasKnowledge) {
            List<String> filtered = new ArrayList<>();
            List<String> kbTools = List.of(
                    ToolDefinitions.TOOL_KNOWLEDGE_SEARCH, ToolDefinitions.TOOL_GREP_CHUNKS,
                    ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS, ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH,
                    ToolDefinitions.TOOL_GET_DOCUMENT_INFO, ToolDefinitions.TOOL_DATABASE_QUERY,
                    ToolDefinitions.TOOL_DATA_ANALYSIS, ToolDefinitions.TOOL_DATA_SCHEMA,
                    ToolDefinitions.TOOL_WIKI_READ_PAGE, ToolDefinitions.TOOL_WIKI_SEARCH,
                    ToolDefinitions.TOOL_WIKI_READ_SOURCE_DOC, ToolDefinitions.TOOL_WIKI_FLAG_ISSUE,
                    ToolDefinitions.TOOL_WIKI_WRITE_PAGE, ToolDefinitions.TOOL_WIKI_REPLACE_TEXT,
                    ToolDefinitions.TOOL_WIKI_RENAME_PAGE, ToolDefinitions.TOOL_WIKI_DELETE_PAGE,
                    ToolDefinitions.TOOL_WIKI_READ_ISSUE, ToolDefinitions.TOOL_WIKI_UPDATE_ISSUE);
            List<String> effectiveKbTools = new ArrayList<>(kbTools);
            if (!config.isWebSearchEnabled()) {
                effectiveKbTools.add(ToolDefinitions.TOOL_TODO_WRITE);
            }
            for (String toolName : allowedTools) {
                if (!effectiveKbTools.contains(toolName)) {
                    filtered.add(toolName);
                }
            }
            allowedTools = filtered;
            log.info("Pure Agent Mode: Knowledge base tools filtered out, remaining: {}", allowedTools);
        }

        // Web 工具跟运行时开关
        allowedTools.remove(ToolDefinitions.TOOL_WEB_SEARCH);
        allowedTools.remove(ToolDefinitions.TOOL_WEB_FETCH);
        if (config.isWebSearchEnabled()) {
            allowedTools.add(ToolDefinitions.TOOL_WEB_SEARCH);
            allowedTools.add(ToolDefinitions.TOOL_WEB_FETCH);
        }

        // memory 工具跟开关：先摘，可用才挂回（"关掉"与"没存过"要答得不同）
        allowedTools.remove(ToolDefinitions.TOOL_SEARCH_MEMORY);
        if (memoryService.memoryAvailable()) {
            allowedTools.add(ToolDefinitions.TOOL_SEARCH_MEMORY);
        } else {
            log.info("search_memory not registered: long-term memory is off for this request");
        }

        // 硬安全网
        List<String> ragToolSet = List.of(
                ToolDefinitions.TOOL_KNOWLEDGE_SEARCH, ToolDefinitions.TOOL_GREP_CHUNKS,
                ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS, ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH,
                ToolDefinitions.TOOL_GET_DOCUMENT_INFO, ToolDefinitions.TOOL_DATABASE_QUERY);
        List<String> allWikiToolSet = List.of(
                ToolDefinitions.TOOL_WIKI_READ_PAGE, ToolDefinitions.TOOL_WIKI_SEARCH,
                ToolDefinitions.TOOL_WIKI_READ_SOURCE_DOC, ToolDefinitions.TOOL_WIKI_FLAG_ISSUE,
                ToolDefinitions.TOOL_WIKI_WRITE_PAGE, ToolDefinitions.TOOL_WIKI_REPLACE_TEXT,
                ToolDefinitions.TOOL_WIKI_RENAME_PAGE, ToolDefinitions.TOOL_WIKI_DELETE_PAGE,
                ToolDefinitions.TOOL_WIKI_READ_ISSUE, ToolDefinitions.TOOL_WIKI_UPDATE_ISSUE);
        if (!hasWikiKb) {
            allowedTools.removeIf(allWikiToolSet::contains);
        }
        if (!hasVectorKb) {
            allowedTools.removeIf(ragToolSet::contains);
        }

        // Dedup 保序
        allowedTools = new ArrayList<>(new java.util.LinkedHashSet<>(allowedTools));
        return new ToolPlan(allowedTools, wikiScopes, wikiKbIds, wikiRoutes);
    }

    /** 域侧外部工具（内置工具由 agent-engine 的工厂注册）。 */
    private List<AgentTool> buildTools(QaAgentConfig config, ToolPlan plan, Reranker rerankModel,
            String sessionId) {
        List<AgentTool> out = new ArrayList<>();
        String toolOwnerId = SessionOwnerIds.currentSessionOwnerId();
        for (String toolName : plan.allowedToolNames()) {
            AgentTool toolToRegister = null;
            switch (toolName) {
                // 思考/待办是**引擎内置工具**：由 agent-engine 的工厂按同一份允许清单注册
                case ToolDefinitions.TOOL_THINKING, ToolDefinitions.TOOL_TODO_WRITE -> {
                }
                // 检索/会话/记忆/DB 族：seam → 真实服务经 AgentToolBackends
                case ToolDefinitions.TOOL_KNOWLEDGE_SEARCH, ToolDefinitions.TOOL_GREP_CHUNKS,
                        ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS,
                        ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH,
                        ToolDefinitions.TOOL_GET_DOCUMENT_INFO,
                        ToolDefinitions.TOOL_SEARCH_CONVERSATIONS,
                        ToolDefinitions.TOOL_SEARCH_MEMORY, ToolDefinitions.TOOL_DATABASE_QUERY,
                        ToolDefinitions.TOOL_DATA_SCHEMA, ToolDefinitions.TOOL_DATA_ANALYSIS ->
                        toolToRegister = toolBackends.createTool(toolName,
                                config.getSearchTargets(), rerankModel, toolOwnerId, sessionId,
                                config.getRetrievalConfig() == null
                                        ? KnowledgeSearchTool.SearchConfig.defaults()
                                        : config.getRetrievalConfig().toSearchConfig());
                // wiki 族 10 件
                case ToolDefinitions.TOOL_WIKI_READ_PAGE, ToolDefinitions.TOOL_WIKI_SEARCH,
                        ToolDefinitions.TOOL_WIKI_READ_SOURCE_DOC, ToolDefinitions.TOOL_WIKI_FLAG_ISSUE,
                        ToolDefinitions.TOOL_WIKI_WRITE_PAGE, ToolDefinitions.TOOL_WIKI_REPLACE_TEXT,
                        ToolDefinitions.TOOL_WIKI_RENAME_PAGE, ToolDefinitions.TOOL_WIKI_DELETE_PAGE,
                        ToolDefinitions.TOOL_WIKI_READ_ISSUE, ToolDefinitions.TOOL_WIKI_UPDATE_ISSUE ->
                        toolToRegister = toolBackends.createWikiTool(toolName,
                                config.getSearchTargets(), plan.wikiScopes(), plan.wikiKbIds(), plan.wikiRoutes());
                // web 两件
                case ToolDefinitions.TOOL_WEB_SEARCH, ToolDefinitions.TOOL_WEB_FETCH ->
                        toolToRegister = toolBackends.createWebTool(toolName,
                                config.getWebSearchMaxResults(), config.getWebSearchProviderId());
                case ToolDefinitions.TOOL_SHELL_EXEC, ToolDefinitions.TOOL_READ_FILE,
                        ToolDefinitions.LEGACY_TOOL_READ_SKILL, ToolDefinitions.LEGACY_TOOL_EXECUTE_SKILL_SCRIPT,
                        ToolDefinitions.TOOL_LIST_SANDBOX_FILES, ToolDefinitions.LEGACY_TOOL_READ_SANDBOX_FILE,
                        ToolDefinitions.TOOL_WRITE_SANDBOX_FILE, ToolDefinitions.TOOL_EDIT_SANDBOX_FILE -> {
                    // Bound to the resolved sandbox manager in the file/shell registration
                    // steps（同款 continue；dev 无 sandbox → 恒走此分支跳过）
                }
                default -> log.warn("Unknown tool: {}", toolName);
            }
            if (toolToRegister != null) {
                if (!toolToRegister.getName().equals(toolName)) {
                    log.warn("Tool name mismatch: expected {}, got {}", toolName, toolToRegister.getName());
                }
                out.add(toolToRegister);
            }
        }
        log.info("Assembled {} external tool(s)", out.size());
        return out;
    }

}
