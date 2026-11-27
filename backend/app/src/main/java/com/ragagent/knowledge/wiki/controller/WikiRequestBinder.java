package com.ragagent.knowledge.wiki.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.RequestFields;
import com.ragagent.knowledge.wiki.api.WikiCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wiki HTTP 层的请求解析与绑定：查询参数清洗、宽松整数解析、
 * 空白裁剪、raw-JSON 请求体绑定（必填校验文案逐字固定）。
 * 全部静态、零字段依赖；绑定三件以 ObjectMapper 首参传入
 * ——必须沿用 Spring 注入的 mapper（其 lenient 语义是行为的一部分）。
 */
final class WikiRequestBinder {

    private static final Logger log = LoggerFactory.getLogger(WikiRequestBinder.class);

    private WikiRequestBinder() {}

    /**
     * catch-all 路径参数捕获值带前导 "/"，
     * 先剥掉再去首尾空白。
     */
    static String getSlugParam(String raw) {
        if (raw == null) {
            return "";
        }
        String slug = raw.startsWith("/") ? raw.substring(1) : raw;
        return trimSpace(slug);
    }

    /**
     * 按 "/" 切分、逐段去首尾空白、
     * 丢掉空段；整串为空时返回空列表（服务层同样视为"不过滤"）。
     */
    static List<String> parseWikiCategoryPath(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || trimSpace(raw).isEmpty()) {
            return out;
        }
        for (String part : raw.split("/", -1)) {
            String trimmed = trimSpace(part);
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    /** 缺席与空值都返回 ""。 */
    static String q(HttpServletRequest request, String name) {
        String v = request.getParameter(name);
        return v == null ? "" : v;
    }

    /** 查询参数是否存在（区分"提供了空值"与"没提供"）。 */
    static boolean hasParam(HttpServletRequest request, String name) {
        return request.getParameterMap().containsKey(name);
    }

    /**
     * <b>存在即返回其值</b>（哪怕是空串），
     * 只有完全缺席才回落到默认值。
     */
    static String query(HttpServletRequest request, String name, String def) {
        return hasParam(request, name) ? q(request, name) : def;
    }

    /** 宽松整数解析：解析失败返回 0。 */
    static int atoi(String s) {
        Integer v = atoiOrNull(s);
        return v == null ? 0 : v;
    }

    /** 返回 null 表示解析失败（用于"解析成功才生效"的分支）。 */
    static Integer atoiOrNull(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 按完整 Unicode 空白集合裁剪
     * （Java 的 {@code String.trim()} 只认 &lt;= U+0020，会漏掉 NBSP 等）。
     */
    static String trimSpace(String s) {
        if (s == null) {
            return "";
        }
        int start = 0;
        int end = s.length();
        while (start < end) {
            int cp = s.codePointAt(start);
            if (!isUnicodeWhitespace(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = s.codePointBefore(end);
            if (!isUnicodeWhitespace(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        return s.substring(start, end);
    }

    static long currentTenantId() {
        Long tenantId = TenantContext.currentTenantId();
        return tenantId == null ? 0L : tenantId;
    }

    static String sanitize(String value) {
        return LogSanitizer.sanitize(value);
    }

    /**
     * 请求体解析：空 body → {@code EOF} 文案；否则解析。
     *
     * <p>先拿到 JsonNode 而不是直接绑到 DTO，是为了能在同一处执行
     * 必填字段校验（Jackson 不做这类校验）。</p>
     */
    static JsonNode readJsonBody(ObjectMapper json, String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }
        try {
            JsonNode node = json.readTree(rawBody);
            if (node == null || node.isNull()) {
                // "null" 请求体按 no-op 处理，各字段保持零值。
                // 用 null 节点继续走 required 校验会 NPE，这里换成一个空对象。
                return json.createObjectNode();
            }
            if (!node.isObject()) {
                throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400,
                        ToolJson.expectedObjectMessage(node));
            }
            return node;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to parse wiki request body", e);
            throw BizException.of(WikiCode.REQUEST_BODY_MALFORMED, 400);
        }
    }

    /** 把已解析的 JSON 节点绑到 DTO。 */
    static <T> T toType(ObjectMapper json, JsonNode node, Class<T> type) {
        try {
            return json.treeToValue(node, type);
        } catch (Exception e) {
            log.warn("Failed to bind wiki request body", e);
            throw BizException.of(WikiCode.REQUEST_BODY_MALFORMED, 400);
        }
    }

    /** {@link #readJsonBody} + {@link #toType} 的组合（无 required 字段的 DTO 用它）。 */
    static <T> T bind(ObjectMapper json, String rawBody, Class<T> type) {
        return toType(json, readJsonBody(json, rawBody), type);
    }

    /**
     * 必填字段校验。
     *
     * <p>报错文案见 {@link RequestFields#message}（字段级、camelCase 字段名），
     * 多个字段同时失败时用换行连接。</p>
     *
     * @param fields     字段的<b>声明序</b>（决定报错顺序）
     * @return 校验错误串；全部通过时返回 null
     */
    static String requiredFieldErrors(JsonNode node, String... fields) {
        StringBuilder sb = new StringBuilder();
        for (String field : fields) {
            if (!isZeroValue(node.get(toJsonName(field)))) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(RequestFields.message(field, "required"));
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 空白判定（两个判定取并集才覆盖完整 Unicode 空白集合）。 */
    private static boolean isUnicodeWhitespace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    /** 字段名 → JSON 键（本模块涉及的字段都是单驼峰转蛇形，逐字列出避免猜错）。 */
    private static String toJsonName(String fieldName) {
        return switch (fieldName) {
            case "Slug" -> "slug";
            case "Version" -> "version";
            case "Status" -> "status";
            default -> fieldName;
        };
    }

    /** 必填校验的零值判定：缺失 / null / "" / 0 都算零值。 */
    private static boolean isZeroValue(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return true;
        }
        if (v.isTextual()) {
            return v.asText().isEmpty();
        }
        if (v.isNumber()) {
            return v.asDouble() == 0d;
        }
        if (v.isBoolean()) {
            return !v.asBoolean();
        }
        return false;
    }
}
