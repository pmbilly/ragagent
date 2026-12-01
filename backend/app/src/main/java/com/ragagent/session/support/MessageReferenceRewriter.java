package com.ragagent.session.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentengine.api.AgentStep;
import com.ragagent.agentengine.api.AgentToolCall;
import com.ragagent.channel.api.MessageImage;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.session.domain.message.Message;
import com.ragagent.storage.support.Rewriter;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 消息历史响应的存储引用重写。
 *
 * <p> 从 {@link Rewriter} 搬来：这段代码操作的是**会话实体**（{@code Message}/
 * {@code MessageImage}/{@code AgentStep}），留在存储域会让 {@code storage} 反向依赖 {@code session}
 * （即 {@code session ⇄ storage} 环）。URL 重写内核仍在 {@link Rewriter}，本类只做"消息 → 字段级重写"的编排：
 * 因此依赖方向是"会话 → 存储"，单向。</p>
 *
 * <p>生产调用方：{@code MessageController} 的消息列表端点（{@code rewriter.rewriteMessagesResponse}），
 * 以及实时流收尾（{@code AgentStreamBridge}/{@code QaTurnFinalizer} 用同一套规则校正
 * complete 下发与落库正文）。行为有 {@code MessageReferenceRewriterTest} 覆盖。</p>
 */
public class MessageReferenceRewriter {

    private final Rewriter rewriter;

    public MessageReferenceRewriter(Rewriter rewriter) {
        this.rewriter = rewriter;
    }


    /**
     * {@code cloneMessages} 用的 mapper——**与 HTTP 那个不是同一个**，也刻意不是。
     *
     * <p>深拷贝走的是 JSON 序列化/反序列化往返
     * （拷贝嵌套列表与 agent steps，且与源列表解耦），
     * 不是产出响应字节。所以只需要能把 {@code Message} 完整读回来即可，
     * 时间格式无所谓——但 {@code JavaTimeModule} 不能少，
     * 否则 {@code created_at} 这类字段直接抛 {@code InvalidDefinitionException}。</p>
     */
    private static final ObjectMapper CLONE_MAPPER = JsonMappers.lenient();

    /**
     * 返回重写后的消息**副本**，
     * 调用方因此能保住原对象（例如来自 service 缓存的那些）。禁用时原样返回。
     */
    public List<Message> rewriteMessagesResponse(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return messages;
        }
        // 媒体校正与 URL 重写解耦：没有配置外链（rewriter 关闭）时也要跑，
        // 否则模型写错的封面/播放路径不会被修，前端一直 404；
        // 但真的没有要改的内容时保持原对象（调用方可能持有缓存实体）。
        if (!rewriter.enabled() && !needsMediaCorrection(messages)) {
            return messages;
        }
        List<Message> out = cloneMessages(messages);
        rewriteMessages(out);
        return out;
    }

    /**
     * 经 JSON 深拷贝，
     * 使嵌套列表与 agent steps 与源列表互不共享。
     *
     * <p>这次往返会**丢掉不参与 JSON 序列化的字段**
     * （{@code rendered_content} / {@code execution_context}）——
     * 它们本来就不出响应，所以不可见；但这是刻意的行为，别"顺手修好"。</p>
     */
    private static List<Message> cloneMessages(List<Message> messages) {
        try {
            String json = CLONE_MAPPER.writeValueAsString(messages);
            return CLONE_MAPPER.readValue(json, new TypeReference<List<Message>>() {});
        } catch (Exception e) {
            // 往返失败就退回原列表
            return messages;
        }
    }

    /**
     * 把消息历史响应里的存储引用换成
     * 客户端能直接加载的图片 URL。<b>就地改写</b>。
     */
    public void rewriteMessages(List<Message> messages) {
        if (messages == null) {
            return;
        }
        // 媒体校正与 URL 重写无关：即使没有配置外链（rewriter 关闭）也要跑，
        // 否则模型写错的封面路径会一直 404。
        for (Message message : messages) {
            if (message == null) {
                continue;
            }
            message.setContent(correctMediaRefs(message));
        }
        if (!rewriter.enabled()) {
            return;
        }
        for (Message message : messages) {
            if (message == null) {
                continue;
            }
            message.setContent(rewriter.rewrite(message.getContent()));
            if (message.getImages() != null) {
                for (MessageImage image : message.getImages()) {
                    image.setUrl(rewriter.rewriteRef(image.getUrl()));
                    image.setCaption(rewriter.rewrite(image.getCaption()));
                }
            }
            message.setKnowledgeReferences(rewriter.copyReferences(message.getKnowledgeReferences()));
            rewriteAgentSteps(message.getAgentSteps());
        }
    }

    /** 是否有消息的媒体引用需要校正（纯函数判定，不改动入参）。 */
    private static boolean needsMediaCorrection(List<Message> messages) {
        for (Message message : messages) {
            if (message == null) {
                continue;
            }
            String content = message.getContent();
            if (content != null && !content.equals(correctMediaRefs(message))) {
                return true;
            }
        }
        return false;
    }

    /** 媒体引用：{@code local://…/exports/xxx.mp4}（视频/音频）或图片。 */
    private static final java.util.regex.Pattern MEDIA_TOKEN =
            java.util.regex.Pattern.compile(
                    "(?:storage://[0-9A-Za-z_-]+/)?(?:local|resource|minio|s3|cos|tos|oss|obs|ks3)://"
                            + "[^\\s)\"'<>]+");

    private static final java.util.regex.Pattern POSTER_TAG =
            java.util.regex.Pattern.compile("(?is)<poster>([^<]+)</poster>");

    private static final java.util.regex.Pattern PLAY_TAG =
            java.util.regex.Pattern.compile("(?is)<play>([^<]+)</play>");

    /** 媒体分块的元信息行：{@code - poster: local://…} */
    private static final java.util.regex.Pattern POSTER_LINE =
            java.util.regex.Pattern.compile("(?mi)^\\s*[-*]\\s*poster:\\s*(\\S+)");

    /** 媒体分块的元信息行：{@code - media: local://…} */
    private static final java.util.regex.Pattern MEDIA_LINE =
            java.util.regex.Pattern.compile("(?mi)^\\s*[-*]\\s*media:\\s*(\\S+)");

    private static final java.util.regex.Pattern MEDIA_EXT = java.util.regex.Pattern.compile(
            "(?i).*\\.(?:mp4|mov|m4v|webm|mkv|avi|mp3|wav|m4a|flac|ogg)(?:[?#].*)?$");

    private static final java.util.regex.Pattern IMAGE_EXT = java.util.regex.Pattern.compile(
            "(?i).*\\.(?:jpg|jpeg|png|webp|gif|bmp)(?:[?#].*)?$");

    /**
     * 用**真实**媒体引用校正回答正文。
     *
     * <p>模型会照着分块里的 {@code poster=…} / 播放链接复述，但可能把文档句柄拼进文件名
     * （例如把 {@code cover-839e….jpg} 写成 {@code cover-d1_….jpg}），导致前端 404、封面丢失。
     * 真值有两个来源：工具结果（{@code <media>} 块 / 分块正文），以及消息自带的
     * {@code knowledge_references[].metadata.mediaRefs}——工具结果被历史压缩成计数后，
     * 后者仍然保留。正文里同类型引用按尾部签名匹配；匹配不到且文件名不同族时保持原样，
     * 宁可不改也不猜错。</p>
     */
    public static String correctMediaRefs(Message message) {
        if (message == null) {
            return "";
        }
        return correctMediaRefs(message.getContent(), message);
    }

    /**
     * 用 {@code candidateSource} 的工具结果 / 引用元数据校正一段正文。
     *
     * <p>实时流收尾把同一份候选应用到 complete 事件的 finalAnswer；历史读路径
     * 仍走 {@link #correctMediaRefs(Message)}。</p>
     */
    public static String correctMediaRefs(String content, Message candidateSource) {
        if (content == null || content.isEmpty()) {
            return content == null ? "" : content;
        }
        if (candidateSource == null) {
            return content;
        }
        java.util.Set<String> mediaRefs = new java.util.LinkedHashSet<>();
        java.util.Set<String> posterRefs = new java.util.LinkedHashSet<>();
        if (candidateSource.getAgentSteps() != null) {
            for (AgentStep step : candidateSource.getAgentSteps()) {
                if (step == null || step.getToolCalls() == null) {
                    continue;
                }
                for (AgentToolCall call : step.getToolCalls()) {
                    if (call == null || call.getResult() == null) {
                        continue;
                    }
                    String output = call.getResult().getOutput();
                    collect(output, POSTER_TAG, posterRefs);
                    collect(output, POSTER_LINE, posterRefs);
                    collect(output, PLAY_TAG, mediaRefs);
                    collect(output, MEDIA_LINE, mediaRefs);
                    // 工具结果的结构化 data 里也带分块正文（results[].content）
                    collectFromObject(call.getResult().getData(), posterRefs, mediaRefs);
                }
            }
        }
        collectReferenceMediaRefs(candidateSource, posterRefs, mediaRefs);
        if (mediaRefs.isEmpty() && posterRefs.isEmpty()) {
            return content;
        }
        java.util.regex.Matcher m = MEDIA_TOKEN.matcher(content);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String token = m.group();
            String replacement = token;
            if (MEDIA_EXT.matcher(token).matches()) {
                replacement = pickReplacement(token, mediaRefs);
            } else if (IMAGE_EXT.matcher(token).matches()) {
                replacement = pickReplacement(token, posterRefs);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * 从候选里挑出该引用应有的值。
     *
     * <p>顺序：本身就是已知值 → 按**尾部签名**唯一匹配（模型常把文档句柄 d1/b2 拼进
     * 文件名，如 {@code cover-d1_624238583779583.jpg}，而真名是
     * {@code cover-39c1e550-…_624238583779583.jpg}，尾部一致）→ 只有一个候选项且文件名同族时直取。</p>
     */
    private static String pickReplacement(String token, java.util.Set<String> candidates) {
        if (candidates.contains(token)) {
            return token;
        }
        String signature = tailSignature(token);
        String matched = null;
        int hits = 0;
        for (String candidate : candidates) {
            if (signature.equals(tailSignature(candidate))) {
                matched = candidate;
                hits++;
            }
        }
        if (hits == 1) {
            return matched;
        }
        if (candidates.size() == 1) {
            String only = candidates.iterator().next();
            if (sameFileFamily(token, only)) {
                return only;
            }
        }
        return token;
    }

    /**
     * 文件名首段（首个 {@code -} / {@code _} 之前，忽略大小写）与扩展名相同才算同族：
     * 尾部签名也匹配不上时，避免把正文里的图表（{@code chart-*.png}）换成封面。
     */
    static boolean sameFileFamily(String a, String b) {
        String family = fileFamily(a);
        return !family.isEmpty() && family.equals(fileFamily(b));
    }

    private static String fileFamily(String ref) {
        if (ref == null || ref.isEmpty()) {
            return "";
        }
        String name = ref.substring(ref.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot) : "";
        String stem = dot >= 0 ? name.substring(0, dot) : name;
        int cut = stem.length();
        for (char separator : new char[] {'-', '_'}) {
            int index = stem.indexOf(separator);
            if (index >= 0) {
                cut = Math.min(cut, index);
            }
        }
        return stem.substring(0, cut) + ext;
    }

    /** 文件名最后一段（下划线之后 / 扩展名起）：用于跨“句柄前缀被改坏”的匹配。 */
    static String tailSignature(String ref) {
        if (ref == null || ref.isEmpty()) {
            return "";
        }
        String name = ref.substring(ref.lastIndexOf('/') + 1);
        int underscore = name.lastIndexOf('_');
        if (underscore >= 0 && underscore + 1 < name.length()) {
            return name.substring(underscore + 1);
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot) : name;
    }

    /** 结构化结果里递归找字符串，按同样的标签/元信息行收集媒体引用。 */
    private static void collectFromObject(Object node, java.util.Set<String> posterRefs,
            java.util.Set<String> mediaRefs) {
        if (node == null) {
            return;
        }
        if (node instanceof String text) {
            collect(text, POSTER_TAG, posterRefs);
            collect(text, POSTER_LINE, posterRefs);
            collect(text, PLAY_TAG, mediaRefs);
            collect(text, MEDIA_LINE, mediaRefs);
            return;
        }
        if (node instanceof java.util.Map<?, ?> map) {
            for (Object value : map.values()) {
                collectFromObject(value, posterRefs, mediaRefs);
            }
            return;
        }
        if (node instanceof java.util.Collection<?> list) {
            for (Object value : list) {
                collectFromObject(value, posterRefs, mediaRefs);
            }
        }
    }

    private static void collect(String text, java.util.regex.Pattern tag, java.util.Set<String> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        java.util.regex.Matcher m = tag.matcher(text);
        while (m.find()) {
            String value = m.group(1).trim();
            if (!value.isEmpty()) {
                out.add(value);
            }
        }
    }

    /**
     * 引用元数据里的媒体真值：{@code knowledge_references[].metadata.mediaRefs}
     * （JSON 串，含 {@code mediaRef} / {@code posterRef}）。
     *
     * <p>工具结果落库时只留计数，正文校正靠这里兜底；缺失或损坏时跳过。</p>
     */
    private static void collectReferenceMediaRefs(Message message,
            Set<String> posterRefs, Set<String> mediaRefs) {
        if (message.getKnowledgeReferences() == null) {
            return;
        }
        for (SearchResult ref : message.getKnowledgeReferences()) {
            if (ref == null || ref.getMetadata() == null) {
                continue;
            }
            String raw = ref.getMetadata().get("mediaRefs");
            if (raw == null || raw.isBlank()) {
                continue;
            }
            JsonNode node;
            try {
                node = JsonMappers.lenient().readTree(raw);
            } catch (IOException e) {
                continue;
            }
            if (node == null || !node.isObject()) {
                continue;
            }
            String poster = node.path("posterRef").asText("");
            String media = node.path("mediaRef").asText("");
            if (!poster.isEmpty()) {
                posterRefs.add(poster);
            }
            if (!media.isEmpty()) {
                mediaRefs.add(media);
            }
        }
    }

    /**
     * 覆盖推理轨迹——
     * 工具输出里嵌着检索到的图与生成的图表的 Markdown 图片。
     *
     * <p>只改这四个字段（{@code thought} / {@code reasoning_content} /
     * {@code tool_calls[].reflection} / {@code tool_calls[].result.output}），
     * {@code result.data} 之类**不动**——刻意只覆盖这四处。</p>
     */
    private void rewriteAgentSteps(List<AgentStep> steps) {
        if (steps == null) {
            return;
        }
        for (AgentStep step : steps) {
            if (step == null) {
                continue;
            }
            step.setThought(rewriter.rewrite(step.getThought()));
            step.setReasoningContent(rewriter.rewrite(step.getReasoningContent()));
            if (step.getToolCalls() == null) {
                continue;
            }
            for (AgentToolCall call : step.getToolCalls()) {
                if (call == null) {
                    continue;
                }
                call.setReflection(rewriter.rewrite(call.getReflection()));
                if (call.getResult() != null) {
                    call.getResult().setOutput(rewriter.rewrite(call.getResult().getOutput()));
                }
            }
        }
    }
}
