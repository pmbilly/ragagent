package com.ragagent.session.rag.support;

import com.ragagent.agentengine.api.PromptComposer;
import com.ragagent.knowledge.api.image.ImageInfoEnricher;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ModelContext;
import com.ragagent.modelruntime.api.ModelContextFactory;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.modelruntime.api.ToolResult;
import com.ragagent.retrieval.api.ChunkTypes;
import com.ragagent.session.rag.PipelineCommon;
import com.ragagent.session.rag.PipelineState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型上下文装配：把检索结果里的位置 ID 换成请求内 model 句柄。
 *
 * <h2>流程</h2>
 * prepareMessagesWithHistory 渲染基础消息 → 系统提示词尾接 Registry.ProtocolPrompt →
 * MergeResult 有内容时把知识行/web 行分别组装成两条 ModelToolResult（display_type=
 * search_results / web_search_results）注入消息：优先替换消息里现存的 RenderedContexts
 * 文本，替换失败则前置到最后一条消息。
 *
 * <p>FAQ 优先时 orderedPipelineReferences 把 FAQ 结果排到前面注册（句柄序 = 引用序）。
 * Registry 承担句柄表/协议提示词/工具结果渲染的全部字节面。</p>
 */
public final class ChatReferenceAssembler {

    private ChatReferenceAssembler() {}

    /**
     * 返回消息与 Registry 的组装结果。
     * citationsEnabled 为 null 视为开启（Registry 的构造参数语义）。
     */
    public static Assembly prepareMessagesWithModelContext(PipelineState chatManage, ModelContextFactory modelContextFactory) {
        boolean citationsEnabled = chatManage == null || chatManage.citationsEnabled();
        ModelContext registry = modelContextFactory.create(citationsEnabled);
        if (chatManage == null) {
            return new Assembly(new ArrayList<>(), registry);
        }
        List<ChatMessage> messages = PipelineCommon.prepareMessagesWithHistory(chatManage);
        if (!messages.isEmpty()) {
            messages.get(0).setContent(
                    PromptComposer.appendProtocol(messages.get(0).getContent(), registry.protocolPrompt()));
        }
        if (chatManage.getMerged().getResults() == null || chatManage.getMerged().getResults().isEmpty()
                || messages.isEmpty()) {
            return new Assembly(messages, registry);
        }

        List<SearchResult> ordered = orderedPipelineReferences(chatManage);
        List<SearchResult> knowledgeResults = new ArrayList<>();
        List<Map<String, Object>> knowledgeRows = new ArrayList<>();
        List<Map<String, Object>> webRows = new ArrayList<>();
        for (SearchResult result : ordered) {
            if (result == null) {
                continue;
            }
            if (isPipelineWebReference(result)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("url", result.getId());
                row.put("title", firstPipelineTitle(result));
                row.put("snippet", result.getContent());
                row.put("publishedAt", result.getMetadata() == null
                        ? null : result.getMetadata().get("published_at"));
                webRows.add(row);
                continue;
            }
            knowledgeResults.add(result);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("chunkId", result.getId());
            row.put("knowledgeId", result.getKnowledgeId());
            row.put("knowledgeBaseId", result.getKnowledgeBaseId());
            row.put("knowledgeTitle", firstPipelineTitle(result));
            row.put("chunkIndex", result.getChunkIndex());
            row.put("chunkType", result.getChunkType());
            row.put("content", getEnrichedPassageForChat(result));
            knowledgeRows.add(row);
        }
        // SearchResult 字段默认可为 null，Registry 按非空契约读取，这里补齐空串
        for (SearchResult r : knowledgeResults) {
            if (r.getKnowledgeBaseId() == null) {
                r.setKnowledgeBaseId("");
            }
        }
        registry.registerSearchResults(knowledgeResults);
        List<String> contextParts = new ArrayList<>();
        if (!knowledgeRows.isEmpty()) {
            ToolResult result = new ToolResult();
            result.setSuccess(true);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("displayType", "search_results");
            data.put("results", knowledgeRows);
            result.setData(data);
            contextParts.add(registry.modelToolResult(result));
        }
        if (!webRows.isEmpty()) {
            ToolResult result = new ToolResult();
            result.setSuccess(true);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("displayType", "web_search_results");
            data.put("results", webRows);
            result.setData(data);
            contextParts.add(registry.modelToolResult(result));
        }
        String modelContexts = String.join("\n", contextParts);
        if (modelContexts.trim().isEmpty()) {
            return new Assembly(messages, registry);
        }

        int last = messages.size() - 1;
        boolean replaced = false;
        int[] candidates = {0, last};
        for (int index : candidates) {
            if (!chatManage.getAnswer().getRenderedContexts().isEmpty()
                    && messages.get(index).getContent().contains(chatManage.getAnswer().getRenderedContexts())) {
                messages.get(index).setContent(messages.get(index).getContent()
                        .replace(chatManage.getAnswer().getRenderedContexts(), modelContexts));
                replaced = true;
            }
        }
        if (!replaced) {
            messages.get(last).setContent(modelContexts + "\n\n" + messages.get(last).getContent());
        }
        return new Assembly(messages, registry);
    }

    /** (messages, registry) 组装结果。 */
    public record Assembly(List<ChatMessage> messages, ModelContext registry) {}

    static boolean isPipelineWebReference(SearchResult result) {
        if (result == null) {
            return false;
        }
        return ChunkTypes.WEB_SEARCH.equalsIgnoreCase(result.getChunkType())
                || "web_search".equalsIgnoreCase(result.getKnowledgeSource());
    }

    /** 引用排序：FAQ 优先开启时 FAQ 结果排前。 */
    static List<SearchResult> orderedPipelineReferences(PipelineState chatManage) {
        if (chatManage == null) {
            return null;
        }
        if (!chatManage.isFaqPriorityEnabled()) {
            return chatManage.getMerged().getResults();
        }
        List<SearchResult> ordered = new ArrayList<>(chatManage.getMerged().getResults().size());
        for (SearchResult result : chatManage.getMerged().getResults()) {
            if (result != null && ChunkTypes.FAQ.equals(result.getChunkType())) {
                ordered.add(result);
            }
        }
        for (SearchResult result : chatManage.getMerged().getResults()) {
            if (result != null && !ChunkTypes.FAQ.equals(result.getChunkType())) {
                ordered.add(result);
            }
        }
        return ordered;
    }

    /** 标题取值：知识标题优先，空则回落文件名。 */
    static String firstPipelineTitle(SearchResult result) {
        if (result == null) {
            return "";
        }
        if (!result.getKnowledgeTitle().isEmpty()) {
            return result.getKnowledgeTitle();
        }
        return result.getKnowledgeFilename();
    }
    /** 内容 + 图片信息合并（委托 knowledge.support）。 */
    public static String getEnrichedPassageForChat(SearchResult result) {
        if (result.getContent().isEmpty() && result.getImageInfo().isEmpty()) {
            return "";
        }
        if (result.getImageInfo().isEmpty()) {
            return result.getContent();
        }
        return ImageInfoEnricher.enrichContentWithImageInfoForChat(
                result.getContent(), result.getImageInfo());
    }

}
