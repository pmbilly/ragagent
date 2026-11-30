package com.ragagent.agentengine;

import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.PromptConstants;
import com.ragagent.agentengine.prompt.AgentPromptTemplates;
import com.ragagent.agentengine.prompt.GroundingPrompt;
import com.ragagent.agentengine.prompt.SystemPromptSection;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 系统提示词段表：段 id、顺序、启用条件与内容提供者的唯一声明处。
 */
final class AgentPromptSections {

    private AgentPromptSections() {
    }

    static List<SystemPromptSection> build(
            List<KnowledgeBaseInfo> knowledgeBases,
            boolean webSearchEnabled,
            AgentPrompts.BuildSystemPromptOptions options,
            LocalDate today,
            String... systemPromptTemplate) {
        SectionContext ctx = SectionContext.of(knowledgeBases, webSearchEnabled, options, today, systemPromptTemplate);
        List<SystemPromptSection> sections = new ArrayList<>();
        for (SectionSpec spec : SECTION_SPECS) {
            if (spec.enabled().test(ctx)) {
                sections.add(new SystemPromptSection(spec.id(), spec.content().apply(ctx)));
            }
        }
        return sections;
    }

    /**
     * 段表：段 id、顺序、启用条件与内容提供者的**唯一声明处**。
     *
     * <p>顺序即渲染顺序（{@link #renderSystemPromptSections} 只负责连接）。要加/删/换段，
     * 只改这张表——三条链路里 agent 这条"选哪些段"由此一处可见；快答与 fallback 的段选择在
     * chatpipeline / session 侧，共用的是 L1 {@code PromptComposer} 的拼接原语。</p>
     *
     * <p>{@code enabled} 语义与历史实现逐字对齐：条件不成立时该段**不产生**（不是产空段），
     * 这一点由实录逐字节钉住。</p>
     */
    private static final List<SectionSpec> SECTION_SPECS = List.of(
            new SectionSpec("base", AgentPromptSections::baseSection),
            new SectionSpec("steering", ctx -> AgentPrompts.STEER_GUIDANCE),
            new SectionSpec("runtime_contract", ctx -> AgentPrompts.runtimePromptContract()),
            new SectionSpec("sources", ctx -> GroundingPrompt.formatGroundingGuidance(ctx.selectedTools())),
            new SectionSpec("tools", ctx -> AgentPrompts.formatToolGuidance(ctx.selectedTools())),
            new SectionSpec("output", ctx -> PromptConstants.SOURCED_ANSWER_OUTPUT_PROMPT),
            new SectionSpec("skills", ctx -> AgentPrompts.formatSkillsMetadata(ctx.options().getSkillsMetadata()),
                    ctx -> ctx.options() != null && ctx.options().getSkillsMetadata() != null
                            && !ctx.options().getSkillsMetadata().isEmpty()),
            new SectionSpec("skill_instructions",
                    ctx -> AgentPrompts.formatPinnedSkillInstructions(ctx.options().getPinnedSkillInstructions()),
                    ctx -> ctx.options() != null && ctx.options().getPinnedSkillInstructions() != null
                            && !ctx.options().getPinnedSkillInstructions().isEmpty()),
            new SectionSpec("memory", ctx -> ctx.options().getMemoryPrompt(), ctx -> ctx.options() != null),
            new SectionSpec("protocol", ctx -> ctx.options().getProtocolPrompt(), ctx -> ctx.options() != null));

    /** 段声明：id + 内容提供者 + 启用条件（缺省恒启用）。 */
    private record SectionSpec(String id, Function<SectionContext, String> content,
                               Predicate<SectionContext> enabled) {

        SectionSpec(String id, Function<SectionContext, String> content) {
            this(id, content, ctx -> true);
        }
    }

    /** 一次组装的只读上下文：模板决策与派生开关在构造时冻结，段提供者只读。 */
    private record SectionContext(List<KnowledgeBaseInfo> knowledgeBases, boolean webSearchEnabled,
                                  AgentPrompts.BuildSystemPromptOptions options, LocalDate today,
                                  String template, String language) {

        static SectionContext of(List<KnowledgeBaseInfo> knowledgeBases, boolean webSearchEnabled,
                AgentPrompts.BuildSystemPromptOptions options, LocalDate today, String... systemPromptTemplate) {
            boolean effectiveWebSearch = webSearchEnabled;
            String language = "";
            if (options != null) {
                language = options.getLanguage();
                effectiveWebSearch = options.getSelectedTools() != null
                        && options.getSelectedTools().contains("web_search");
            }
            return new SectionContext(knowledgeBases, effectiveWebSearch, options, today,
                    resolveTemplate(knowledgeBases, options, systemPromptTemplate), language);
        }

        /** 选中工具（无选项 / 未设置 → 空表），供 sources 与 tools 段使用。 */
        List<String> selectedTools() {
            if (options == null || options.getSelectedTools() == null) {
                return List.of();
            }
            return options.getSelectedTools();
        }

        /** 模板优先级：显式模板 > 纯 agent 模板（无知识库）> 渐进 RAG 模板。 */
        private static String resolveTemplate(List<KnowledgeBaseInfo> knowledgeBases,
                AgentPrompts.BuildSystemPromptOptions options, String... systemPromptTemplate) {
            if (systemPromptTemplate != null && systemPromptTemplate.length > 0
                    && systemPromptTemplate[0] != null && !systemPromptTemplate[0].isEmpty()) {
                return systemPromptTemplate[0];
            }
            var cfg = options == null ? null : options.getConfig();
            return knowledgeBases == null || knowledgeBases.isEmpty()
                    ? getPureAgentSystemPrompt(cfg)
                    : getProgressiveRAGSystemPrompt(cfg);
        }
    }

    /** base 段：模板 + 占位符渲染（当前时间 / 语言 / web_search 状态）。 */
    private static String baseSection(SectionContext ctx) {
        String currentTime = ctx.today().format(DateTimeFormatter.ISO_LOCAL_DATE);
        return AgentPrompts.renderPromptPlaceholdersWithStatus(ctx.template(), ctx.knowledgeBases(),
                ctx.webSearchEnabled(), currentTime, ctx.language());
    }

    /** pure 模式的默认系统提示词；无配置/无模板 → ""。 */
    static String getPureAgentSystemPrompt(AgentPromptTemplates.TemplatesConfig cfg) {
        if (cfg != null && cfg.agentSystemPrompt() != null) {
            var t = AgentPromptTemplates.defaultTemplateByMode(cfg.agentSystemPrompt(), "pure");
            if (t != null && !t.content().isEmpty()) {
                return t.content();
            }
        }
        return "";
    }

    /** rag 模式的默认系统提示词。 */
    static String getProgressiveRAGSystemPrompt(AgentPromptTemplates.TemplatesConfig cfg) {
        if (cfg != null && cfg.agentSystemPrompt() != null) {
            var t = AgentPromptTemplates.defaultTemplateByMode(cfg.agentSystemPrompt(), "rag");
            if (t != null && !t.content().isEmpty()) {
                return t.content();
            }
        }
        return "";
    }
}
