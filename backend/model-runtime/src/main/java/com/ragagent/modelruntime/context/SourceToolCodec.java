package com.ragagent.modelruntime.context;

import static com.ragagent.modelruntime.context.ToolArgumentJson.isHttpUrl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.MessageContentPart;
import com.ragagent.modelruntime.api.ToolCall;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * source 句柄的<b>工具参数编解码</b>（自 {@code SourceRegistry} 的同名段外提）。
 *
 * <p>职责：把模型回显的短句柄还原成真实标识（decode）、把本轮注册过的真实标识
 * 压缩成句柄（encode/compact）、按工具契约键闸注册与报告未知句柄。
 * 四张 handle 表与注册/引用面仍在 {@link SourceRegistry}，本类经 {@code reg}
 * 回引用访问；键空间定义在 {@link ToolPolicy#sourceKeySpaces}。</p>
 */
final class SourceToolCodec {

    /** 编解码所需的最小宿：四张句柄表 + 注册/压缩回调，不暴露整个 SourceRegistry。 */
    interface Host {
        HandleStore<SourceRegistry.ChunkReference> chunks();

        HandleStore<?> docs();

        HandleStore<?> kbs();

        HandleStore<?> webs();

        String compactPublicCitations(String text, boolean evidence);

        void registerLegacyToolReferences(String text, boolean evidence);

        String registerChunk(SourceRegistry.ChunkReference ref, boolean evidence);

        String registerDocument(String id);

        String registerKnowledgeBase(String id);

        String registerWeb(String rawUrl, String title, boolean evidence);
    }

    private final Host reg;

    SourceToolCodec(Host reg) {
        this.reg = reg;
    }

    // ── 工具参数编解码 ──

    /** 工具参数策略：某 tool 的某 key 是否归该工具契约。 */
    interface KeyPolicy {
        boolean allowed(String toolName, String key);
    }

    /** 只还原具名工具显式拥有的字段里的句柄。 */
    void decodeToolCallsWithPolicy(List<ToolCall> toolCalls, KeyPolicy policy) {
        for (ToolCall call : toolCalls) {
            String toolName = call.getFunction().getName();
            call.getFunction().setArguments(decodeJSONWithPolicy(
                    call.getFunction().getArguments(), false,
                    key -> policy == null || policy.allowed(toolName, key)));
        }
    }

    /** 只在具名工具声明的 source 契约字段里报告未知句柄。 */
    List<String> unresolvedToolHandlesWithPolicy(String toolName, String raw, KeyPolicy policy) {
        if (raw == null || raw.strip().isEmpty()) {
            return null;
        }
        JsonNode value = SourceProtocol.parseJson(raw);
        if (value == null) {
            return null;
        }
        Set<String> seen = SourceProtocol.setOf();
        collectUnresolvedToolHandles("", value, seen,
                key -> policy == null || policy.allowed(toolName, key));
        List<String> result = new ArrayList<>(seen);
        java.util.Collections.sort(result);
        return result;
    }

    private void collectUnresolvedToolHandles(String key, JsonNode value, Set<String> seen, java.util.function.Predicate<String> allowed) {
        if (value.isTextual()) {
            if (!ToolPolicy.hasSourceKeySpace(key) || !allowed.test(key)) {
                return;
            }
            String handle = value.asText().strip();
            if (SourceProtocol.SHORT_SOURCE_HANDLE.matcher(handle).matches() && durableForHandle(handle).isEmpty()) {
                seen.add(handle);
            }
        } else if (value.isArray()) {
            for (JsonNode item : value) {
                collectUnresolvedToolHandles(key, item, seen, allowed);
            }
        } else if (value.isObject()) {
            for (var e : value.properties()) {
                collectUnresolvedToolHandles(e.getKey(), e.getValue(), seen, allowed);
            }
        }
    }

    /**
     * 压缩回放消息中的已知真实标识，并按工具名闸住 tool 结果的 source 处理。
     * 策略为 null 时保留旧的通用行为。
     */
    List<ChatMessage> encodeMessagesWithPolicies(List<ChatMessage> messages, KeyPolicy argumentPolicy, java.util.function.Predicate<String> resultPolicy) {
        if (messages == null || messages.isEmpty()) {
            return messages;
        }
        List<ChatMessage> out = copyMessages(messages);
        // 第一遍：注册历史工具调用与规范 assistant 引用中的每个持久标识。
        // 两遍形状让早到的 tool 消息能复用只出现在本轮最终答案里的元数据。
        for (int i = 0; i < out.size(); i++) {
            ChatMessage m = out.get(i);
            boolean processToolResult = "tool".equals(m.getRole()) && (resultPolicy == null || resultPolicy.test(m.getName()));
            if ("assistant".equals(m.getRole()) || processToolResult) {
                m.setContent(reg.compactPublicCitations(m.getContent(), false));
                m.setReasoningContent(reg.compactPublicCitations(m.getReasoningContent(), false));
            }
            if (m.getMultiContent() != null && !m.getMultiContent().isEmpty()) {
                List<MessageContentPart> parts =
                        new ArrayList<>(m.getMultiContent());
                m.setMultiContent(parts);
                for (int j = 0; j < parts.size(); j++) {
                    if ("text".equals(parts.get(j).getType()) && ("assistant".equals(m.getRole()) || processToolResult)) {
                        parts.get(j).setText(reg.compactPublicCitations(parts.get(j).getText(), false));
                    }
                }
            }
            if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
                List<ToolCall> calls = new ArrayList<>(m.getToolCalls());
                m.setToolCalls(calls);
                for (ToolCall call : calls) {
                    String toolName = call.getFunction().getName();
                    registerToolArguments(call.getFunction().getArguments(),
                            key -> argumentPolicy == null || argumentPolicy.allowed(toolName, key));
                }
            }
        }
        for (int i = 0; i < out.size(); i++) {
            ChatMessage m = out.get(i);
            if ("tool".equals(m.getRole()) && (resultPolicy == null || resultPolicy.test(m.getName()))) {
                reg.registerLegacyToolReferences(m.getContent(), false);
                m.setContent(compactKnownText(m.getContent()));
            }
            if (m.getToolCalls() != null) {
                for (ToolCall call : m.getToolCalls()) {
                    String toolName = call.getFunction().getName();
                    call.getFunction().setArguments(decodeJSONWithPolicy(
                            call.getFunction().getArguments(), true,
                            key -> argumentPolicy == null || argumentPolicy.allowed(toolName, key)));
                }
            }
        }
        return out;
    }

    private static List<ChatMessage> copyMessages(List<ChatMessage> messages) {
        List<ChatMessage> out = new ArrayList<>(messages.size());
        for (ChatMessage m : messages) {
            ChatMessage c = new ChatMessage();
            c.setRole(m.getRole());
            c.setContent(m.getContent());
            c.setMultiContent(m.getMultiContent());
            c.setName(m.getName());
            c.setToolCallId(m.getToolCallId());
            c.setToolCalls(m.getToolCalls());
            c.setImages(m.getImages());
            c.setReasoningContent(m.getReasoningContent());
            c.setKind(m.getKind());
            out.add(c);
        }
        return out;
    }

    /** 结构化表达式（如 SQL 参数）里已注册 source 句柄的还原；不得用于任意 prose。 */
    String decodeKnownText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return HandleStore.replaceAll(SourceProtocol.SHORT_SOURCE_HANDLE_IN_TEXT, text, handle -> {
            String real = durableForHandle(handle);
            return real.isEmpty() ? handle : real;
        });
    }

    /** 只还原单/双引号或反引号包裹段内的 source 句柄。 */
    String decodeKnownQuotedText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return rewriteQuotedText(text, segment -> HandleStore.replaceAll(SourceProtocol.SHORT_SOURCE_HANDLE_IN_TEXT, segment, handle -> {
            String real = durableForHandle(handle);
            return real.isEmpty() ? handle : real;
        }));
    }

    /** 引号结构文本段内不在本请求 registry 的 handle 形状值。 */
    List<String> unresolvedQuotedTextHandles(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Set<String> seen = SourceProtocol.setOf();
        rewriteQuotedText(text, segment -> {
            Matcher m = SourceProtocol.SHORT_SOURCE_HANDLE_IN_TEXT.matcher(segment);
            while (m.find()) {
                if (durableForHandle(m.group()).isEmpty()) {
                    seen.add(m.group());
                }
            }
            return segment;
        });
        List<String> result = new ArrayList<>(seen);
        java.util.Collections.sort(result);
        return result;
    }

    /** 薄委托：引号段扫描见 {@link ToolArgumentJson#rewriteQuotedText}。 */
    static String rewriteQuotedText(String text, java.util.function.UnaryOperator<String> rewrite) {
        return ToolArgumentJson.rewriteQuotedText(text, rewrite);
    }

    void registerToolArguments(String raw, java.util.function.Predicate<String> allowed) {
        if (raw == null || raw.strip().isEmpty()) {
            return;
        }
        JsonNode value = SourceProtocol.parseJson(raw);
        if (value == null) {
            return;
        }
        registerToolArgumentValue("", value, allowed);
    }

    private void registerToolArgumentValue(String key, JsonNode value, java.util.function.Predicate<String> allowed) {
        if (value.isTextual()) {
            if (allowed.test(key)) {
                registerSourceIdByKey(key, value.asText(), false);
            }
        } else if (value.isArray()) {
            for (JsonNode item : value) {
                registerToolArgumentValue(key, item, allowed);
            }
        } else if (value.isObject()) {
            for (var e : value.properties()) {
                registerToolArgumentValue(e.getKey(), e.getValue(), allowed);
            }
        }
    }

    /**
     * key→source 空间的唯一分派，由 sourceKeySpaces 驱动，
     * 注册与解码的键集合（以及 web 引用的 http/https 守卫）不会漂移。
     */
    void registerSourceIdByKey(String key, String value, boolean evidence) {
        value = value == null ? "" : value.strip();
        if (value.isEmpty() || SourceProtocol.SHORT_SOURCE_HANDLE.matcher(value).matches()) {
            return;
        }
        ToolPolicy.SourceKeySpace space = ToolPolicy.sourceKeySpaceOf(key);
        if (space == null) {
            return;
        }
        switch (space) {
            case CHUNK -> reg.registerChunk(refOf(value), evidence);
            case DOCUMENT -> reg.registerDocument(value);
            case DOCUMENT_REF -> {
                // 存储的 refs 用 "knowledgeID|title"；只有 ID 部分是持久的
                int bar = value.indexOf('|');
                String id = bar < 0 ? value : value.substring(0, bar);
                reg.registerDocument(id.strip());
            }
            case KNOWLEDGE_BASE -> reg.registerKnowledgeBase(value);
            case WEB -> {
                // 只有公共网页成为 web 引用；res://、存储 provider 等内部 scheme
                // 绝不进入 web 句柄空间（CompactKnownText 会二次改写它们）
                if (isHttpUrl(value)) {
                    reg.registerWeb(value, "", evidence);
                }
            }
        }
    }

    private static SourceRegistry.ChunkReference refOf(String chunkId) {
        SourceRegistry.ChunkReference ref = new SourceRegistry.ChunkReference();
        ref.chunkId = chunkId;
        return ref;
    }



    String decodeJSONWithPolicy(String raw, boolean encode, java.util.function.Predicate<String> allowed) {
        if (raw == null || raw.strip().isEmpty()) {
            return raw;
        }
        JsonNode value = SourceProtocol.parseJson(raw);
        if (value == null) {
            return raw;
        }
        value = ModelJsonValues.numbersAsDouble(value);
        value = walkJSON("", value, encode, allowed);
        return ToolJson.write(value);
    }

    private JsonNode walkJSON(String key, JsonNode value, boolean encode, java.util.function.Predicate<String> allowed) {
        if (value.isTextual()) {
            String typed = value.asText();
            if (!allowed.test(key)) {
                return value;
            }
            if (encode) {
                // 编码按精确真实标识（UUID/URL）匹配，不与 prose 冲突，保持 key 无关
                String handle = handleForDurable(typed);
                return handle.isEmpty() ? value : TextNode.valueOf(handle);
            }
            // 解码只针对 ID 键，且值是 handle 形状时才替换
            if (!ToolPolicy.hasSourceKeySpace(key)) {
                return value;
            }
            if (!SourceProtocol.SHORT_SOURCE_HANDLE.matcher(typed.strip()).matches()) {
                return value;
            }
            String real = durableForHandle(typed);
            return real.isEmpty() ? value : TextNode.valueOf(real);
        }
        if (value.isArray()) {
            ArrayNode array = (ArrayNode) value;
            for (int i = 0; i < array.size(); i++) {
                array.set(i, walkJSON(key, array.get(i), encode, allowed));
            }
        } else if (value.isObject()) {
            ObjectNode obj = (ObjectNode) value;
            var fields = obj.properties();
            List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
            fields.forEach(entries::add);
            for (Map.Entry<String, JsonNode> e : entries) {
                obj.set(e.getKey(), walkJSON(e.getKey(), e.getValue(), encode, allowed));
            }
        }
        return value;
    }

    String handleForDurable(String real) {
        String handle = reg.chunks().handleForKey(real);
        if (handle != null) {
            return handle;
        }
        handle = reg.docs().handleForKey(real);
        if (handle != null) {
            return handle;
        }
        handle = reg.kbs().handleForKey(real);
        if (handle != null) {
            return handle;
        }
        handle = reg.webs().handleForKey(SourceProtocol.canonicalWebURL(real));
        // 未命中必须返回空串而不是 null：调用方对返回值直接判空，返回 null 会在
        // MCP 工具参数经此路径时 NPE。
        return handle == null ? "" : handle;
    }

    String durableForHandle(String handle) {
        handle = handle == null ? "" : handle.strip().toLowerCase();
        String real = reg.chunks().resolveValue(handle);
        if (real != null) {
            return real;
        }
        real = reg.docs().resolveValue(handle);
        if (real != null) {
            return real;
        }
        real = reg.kbs().resolveValue(handle);
        if (real != null) {
            return real;
        }
        real = reg.webs().resolveValue(handle);
        if (real != null) {
            return real;
        }
        return "";
    }

    /** 只压缩已从结构化运行时/工具数据注册过的标识；存储引用 token 内的标识不压缩。 */
    String compactKnownText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // 快照横跨全部四张 source 表并按长值优先 GLOBALLY 排序：web URL 可能包含
        // 已注册的 document UUID 作为子串，按表分趟会毁掉长值
        List<HandleStore.Pair<?>> pairs = new ArrayList<>();
        pairs.addAll(reg.chunks().pairs());
        pairs.addAll(reg.docs().pairs());
        pairs.addAll(reg.kbs().pairs());
        pairs.addAll(reg.webs().pairs());
        pairs.sort(Comparator.comparingInt((HandleStore.Pair<?> p) -> p.value.length()).reversed());

        // 存储引用整 token 必须原样保留：文件名里可能嵌着 knowledgeId（封面就是
        // cover-<knowledgeId>_<seq>.jpg）。无差别替换会先把它改成 cover-dN_…，
        // 之后 ResourceRegistry 的 res:// 句柄固化的就是错值，模型再原样复述 → 404。
        Matcher storage = SourceProtocol.STORAGE_REF_IN_TEXT.matcher(text);
        if (!storage.find()) {
            return replaceRegisteredIds(text, pairs);
        }
        StringBuilder out = new StringBuilder();
        int last = 0;
        do {
            out.append(replaceRegisteredIds(text.substring(last, storage.start()), pairs));
            out.append(storage.group());
            last = storage.end();
        } while (storage.find());
        out.append(replaceRegisteredIds(text.substring(last), pairs));
        return out.toString();
    }

    /** 对一段非存储引用文本做已注册 ID 替换（长值优先，减少子串误伤）。 */
    private static String replaceRegisteredIds(String text, List<HandleStore.Pair<?>> pairs) {
        if (text.isEmpty()) {
            return text;
        }
        for (HandleStore.Pair<?> item : pairs) {
            if (!item.value.isEmpty()) {
                text = text.replace(item.value, item.handle);
            }
        }
        return text;
    }


    /** 注册与解码的键→空间分派（转发注册段；ModelOutput 直呼 registry 的同签名）。 */
    void registerSourceIdByKeyForward(String key, String value, boolean evidence) {
        registerSourceIdByKey(key, value, evidence);
    }
}
