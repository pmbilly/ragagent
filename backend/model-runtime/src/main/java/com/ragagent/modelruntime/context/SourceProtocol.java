package com.ragagent.modelruntime.context;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Source 协议常量、正则与纯函数（从 SourceRegistry 外提；字节契约不变）。
 */
final class SourceProtocol {

    private SourceProtocol() {
    }

    // ── 常量：协议提示词（字节即契约） ──

    static final String SOURCE_HANDLE_PROTOCOL_PROMPT = "\n\n## Source handling protocol (system-owned)\n"
            + "Handles are request-local: cN = knowledge chunk, wN = web page, dN = document, bN = knowledge base.\n"
            + "- Use dN and bN only as tool arguments.\n"
            + "- Never expose private handles or raw IDs in user-visible output. Preserve retrieved image URLs.";

    static final String CITATION_ENABLED_PROTOCOL_PROMPT = "\n"
            + "- Citations are enabled. Cite a knowledge chunk with <ref id=\"cN\"/> and a web page with <ref id=\"wN\"/>.\n"
            + "- Cite only cN/wN backed by current tool results, and only for the adjacent claim; never cite dN/bN.\n"
            + "- Handles in history or tool arguments are navigation, not evidence; retrieve before citing.\n"
            + "- MCP results use the matching wN from external_source_candidates; never use a cN for MCP content.\n"
            + "- No handle: use the exact supplied HTTP(S) URL as a Markdown link; otherwise omit. Never invent a source.\n"
            + "- Never output <kb>/<web>; keep each <ref/> inline on the claim's line; respect requested output formats.\n"
            + "- These rules supersede earlier citation instructions.";

    static final String CITATION_DISABLED_PROTOCOL_PROMPT = "\n"
            + "- Citations are disabled. Do not add <ref>, <kb>, <web>, or attribution links. Explicitly requested "
            + "URLs, Wiki navigation links, deliverables, and relevant image URLs are allowed.\n"
            + "- These rules supersede earlier citation instructions.";

    // ── 正则（两处语义修正：\s 用显式类；文本锚 $ 用 \z） ──

    private static final int CASE_INSENSITIVE = Pattern.CASE_INSENSITIVE;
    private static final int DOTALL = Pattern.DOTALL;

    static final Pattern PUBLIC_KB_TAG = Pattern.compile("<kb\\b[^>]*>", CASE_INSENSITIVE | DOTALL);
    static final Pattern PUBLIC_WEB_TAG = Pattern.compile("<web\\b[^>]*>", CASE_INSENSITIVE | DOTALL);
    static final Pattern DOC_ATTR = Pattern.compile("\\bdoc\\s*=\\s*\"([^\"]*)\"", CASE_INSENSITIVE);
    static final Pattern CHUNK_ATTR = Pattern.compile("\\bchunkId\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern PUBLIC_CHUNK_ATTR = Pattern.compile("\\bchunk_id\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern PUBLIC_KB_ATTR = Pattern.compile("\\bkb_id\\s*=\\s*\"([^\"]*)\"", CASE_INSENSITIVE);
    static final Pattern URL_ATTR = Pattern.compile("\\burl\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern TITLE_ATTR = Pattern.compile("\\btitle\\s*=\\s*\"([^\"]*)\"", CASE_INSENSITIVE);
    static final Pattern LEGACY_CHUNK_TAG = Pattern.compile("<(?:chunk|faq)\\b[^>]*>", CASE_INSENSITIVE | DOTALL);
    static final Pattern FAQ_ATTR = Pattern.compile("\\bfaqId\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern KNOWLEDGE_TITLE_ATTR = Pattern.compile("\\bknowledgeTitle\\s*=\\s*\"([^\"]*)\"", CASE_INSENSITIVE);

    static final Pattern REF_TAG = Pattern.compile("<ref\\s+id\\s*=\\s*\"([^\"]+)\"\\s*/?>", CASE_INSENSITIVE);
    static final Pattern REF_CANDIDATE = Pattern.compile("<ref(?:\\s|\\z)[^>]*(?:>|\\z)", CASE_INSENSITIVE | DOTALL);
    static final Pattern MODEL_KB_TAG = Pattern.compile("<kb(?:\\s|\\z)[^>]*(?:>|\\z)", CASE_INSENSITIVE | DOTALL);
    static final Pattern MODEL_WEB_TAG = Pattern.compile("<web(?:\\s|\\z)[^>]*(?:>|\\z)", CASE_INSENSITIVE | DOTALL);

    static final Pattern DOCUMENT_ATTR = Pattern.compile("\\bknowledgeId\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern DOCUMENT_ELEMENT = Pattern.compile("<knowledgeId>\\s*([^<]+?)\\s*</knowledgeId>", CASE_INSENSITIVE | DOTALL);
    static final Pattern KB_ATTR = Pattern.compile("\\b(?:knowledgeBaseId|kbId)\\s*=\\s*\"([^\"]+)\"", CASE_INSENSITIVE);
    static final Pattern KB_ELEMENT = Pattern.compile("<(?:knowledgeBaseId|kbId)>\\s*([^<]+?)\\s*</(?:knowledgeBaseId|kbId)>", CASE_INSENSITIVE | DOTALL);

    static final Pattern SHORT_SOURCE_HANDLE = Pattern.compile("^[cdbw][1-9][0-9]*$", CASE_INSENSITIVE);
    static final Pattern SHORT_SOURCE_HANDLE_IN_TEXT = Pattern.compile("\\b[cdbw][1-9][0-9]*\\b", CASE_INSENSITIVE);

    /**
     * 存储引用整 token：压缩已知 source ID 时必须跳过这些片段。
     *
     * <p>文件名/路径里可能嵌着 knowledgeId 等真实标识（如
     * {@code cover-<knowledgeId>_<seq>.jpg}）；无差别替换会把地址改成
     * {@code cover-d4_…}，资源句柄随后固化错值，模型复述出来必然 404。</p>
     */
    static final Pattern STORAGE_REF_IN_TEXT = Pattern.compile(
            "(?:storage://[0-9A-Za-z_-]+/)?"
                    + "(?:local|resource|minio|s3|cos|tos|oss|obs|ks3)://"
                    + "[^\\t\\n\\u000c\\r )\\]>\"']+");

    static String publicAttr(Pattern expression, String tag) {
        Matcher m = expression.matcher(tag);
        if (!m.find()) {
            return "";
        }
        return HtmlCodec.unescape(m.group(1));
    }

    /**
     * 私有模型协议 → 公共 <kb/>/<web/> 契约。
     * 未知句柄 fail closed 并消失。
     */
    static String escapeAttr(String value) {
        return HtmlCodec.escape(value);
    }

    /** refTagRE.MatchString 的等价（流式展开器判完整 <ref> 标签用）。 */
    static boolean refTagMatches(String tag) {
        return REF_TAG.matcher(tag).find();
    }

    static String escapeText(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ── 小工具 ──

    static String firstNonEmptyOf(String... values) {
        return firstNonEmpty(values);
    }

    static Set<String> setOf() {
        return ConcurrentHashMap.newKeySet();
    }

    static JsonNode parseJson(String raw) {
        return ModelJsonValues.parse(raw);
    }

    /** 正则替换（回调返回值按字面拼回）。 */
    static String replaceAllFunc(Pattern pattern, String text, UnaryOperator<String> fn) {
        Matcher m = pattern.matcher(text);
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        while (m.find()) {
            any = true;
            m.appendReplacement(sb, Matcher.quoteReplacement(fn.apply(m.group())));
        }
        if (!any) {
            return text;
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String canonicalWebURL(String raw) {
        raw = raw == null ? "" : raw.strip();
        int schemeEnd = raw.indexOf("://");
        if (schemeEnd <= 0) {
            return raw;
        }
        String scheme = raw.substring(0, schemeEnd);
        if (!scheme.matches("[a-zA-Z][a-zA-Z0-9+.-]*")) {
            return raw;
        }
        String rest = raw.substring(schemeEnd + 3);
        int hash = rest.indexOf('#');
        if (hash < 0) {
            return raw;
        }
        String authorityAndMore = rest.substring(0, hash);
        int slash = authorityAndMore.indexOf('/');
        String authority = slash < 0 ? authorityAndMore : authorityAndMore.substring(0, slash);
        if (authority.isEmpty()) {
            return raw;
        }
        return raw.substring(0, schemeEnd + 3 + hash);
    }

    static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.strip().isEmpty()) {
                return value;
            }
        }
        return "";
    }

}
