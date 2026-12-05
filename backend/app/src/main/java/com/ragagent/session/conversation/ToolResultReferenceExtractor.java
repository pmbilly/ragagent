package com.ragagent.session.conversation;

import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.TurnMessageGate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 知识检索工具结果 → 消息引用列表的收口。
 *
 * <p>agent 主链没有 classic 管线的 merged results：知识工具结果此前只进
 * {@code tool_result}，assistant 消息的 {@code knowledge_references} 恒为空。
 * 前端的文档级引用标记（{@code DOC-n}/{@code FAQ-n}）要靠引用列表才能解析到
 * 真实 chunkId，列表为空时点击直接拿标记当 chunkId 请求 ⇒ 404。</p>
 *
 * <p>引用 id 按挂件端点契约取 {@code chunkId}（FAQ 取 {@code faqId}），
 * 同时保留 {@code knowledgeId} 供跳转文档详情。</p>
 */
final class ToolResultReferenceExtractor {

    private ToolResultReferenceExtractor() {
    }

    /** 知识检索工具的结构化结果键：{@code displayType} → 列表键。 */
    private static final Map<String, String> LIST_KEYS = Map.of(
            "search_results", "results",
            "grep_results", "chunkResults",
            "knowledge_chunks_list", "chunks");

    /**
     * 把工具结果里的 chunk 条目并入引用列表。
     *
     * @param data             工具结果的结构化数据（{@code displayType} + 结果列表）
     * @param knowledgeRefs    本轮已累积的引用（就地追加，按 id 去重）
     * @param assistantMessage 本轮 assistant 消息（同步落库引用）
     * @param gate             本轮消息锁（与最终答复/快答时间线共用）
     * @return 有新增引用时 {@code true}（调用方据此补发 references 事件）
     */
    static boolean merge(Map<?, ?> data, List<SearchResult> knowledgeRefs, Message assistantMessage,
                         TurnMessageGate gate) {
        List<SearchResult> refs = extract(data);
        if (refs.isEmpty()) {
            return false;
        }
        boolean added = false;
        synchronized (gate.monitor()) {
            Set<String> ids = new LinkedHashSet<>();
            for (SearchResult ref : knowledgeRefs) {
                ids.add(ref.getId());
            }
            for (SearchResult ref : refs) {
                if (ids.add(ref.getId())) {
                    knowledgeRefs.add(ref);
                    added = true;
                }
            }
            if (added) {
                assistantMessage.setKnowledgeReferences(knowledgeRefs);
            }
        }
        return added;
    }

    /** 从知识检索工具的结构化结果提取引用；其它工具、空载荷或空列表返回空。 */
    static List<SearchResult> extract(Map<?, ?> data) {
        if (data == null) {
            return List.of();
        }
        Object displayType = data.get("displayType");
        String listKey = displayType instanceof String type ? LIST_KEYS.get(type) : null;
        if (listKey == null || !(data.get(listKey) instanceof List<?> items) || items.isEmpty()) {
            return List.of();
        }
        String fallbackKnowledgeId = getString(data, "knowledgeId");
        String fallbackTitle = getString(data, "knowledgeTitle");
        List<SearchResult> out = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> row)) {
                continue;
            }
            String id = getString(row, "chunkId");
            boolean faq = id.isEmpty();
            if (faq) {
                id = getString(row, "faqId");
            }
            if (id.isEmpty()) {
                continue;
            }
            SearchResult ref = new SearchResult();
            ref.setId(id);
            String knowledgeId = getString(row, "knowledgeId");
            ref.setKnowledgeId(knowledgeId.isEmpty() ? fallbackKnowledgeId : knowledgeId);
            String title = getString(row, "knowledgeTitle");
            ref.setKnowledgeTitle(title.isEmpty() ? fallbackTitle : title);
            String knowledgeBaseId = getString(row, "knowledgeBaseId");
            if (knowledgeBaseId.isEmpty()) {
                knowledgeBaseId = getString(row, "knowledgeBase");
            }
            ref.setKnowledgeBaseId(knowledgeBaseId);
            ref.setContent(getString(row, "content"));
            if (faq) {
                ref.setChunkType("faq");
            } else {
                String chunkType = getString(row, "chunkType");
                if (!chunkType.isEmpty()) {
                    ref.setChunkType(chunkType);
                }
            }
            int chunkIndex = intValue(row.get("chunkIndex"));
            if (chunkIndex == 0) {
                chunkIndex = intValue(row.get("index"));
            }
            ref.setChunkIndex(chunkIndex);
            out.add(ref);
        }
        return out;
    }

    private static String getString(Map<?, ?> source, String key) {
        Object value = source.get(key);
        return value instanceof String text ? text : "";
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
