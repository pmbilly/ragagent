package com.ragagent.framework.web.error;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 错误响应专用 Locale 解析：标准 {@code Accept-Language} language-range + q 权重，
 * 结果只可能落到七种支持语言或 en-US。
 *
 * <p>不复用 {@code RequestLanguages.localeFromRequest}——后者的环境变量优先级服务 prompt，
 * 不得影响错误响应语言。默认回落 **en-US**（决策记录见
 * {@code docs/internal/plans/error-i18n-baseline/README.md} 偏离表）；关闭系统 Locale 回落：
 * 解析只看请求头，服务器默认语言不影响结果。</p>
 */
@Component
public class ErrorLocaleResolver {

    /** 支持的七种语言（与前端 locales 目录一致）。 */
    private static final List<String> SUPPORTED = List.of(
            "zh-CN", "zh-HK", "en-US", "es-ES", "pt-BR", "ru-RU", "th-TH");

    /** 解析失败时的默认语言（en-US）。 */
    private static final Locale DEFAULT = Locale.forLanguageTag("en-US");

    /**
     * 从请求头解析；无头、空白、无法解析、不支持的语言一律回落 en-US。
     * 结果不再受服务器默认 Locale 干扰（同值等价返回）。
     */
    public Locale resolve(HttpServletRequest request) {
        String header = request == null ? null : request.getHeader("Accept-Language");
        return resolveHeader(header);
    }

    /** 纯头解析（单测可见；无头/空白/无法解析 → en-US）。 */
    public Locale resolveHeader(String header) {
        if (header == null || header.isBlank()) {
            return DEFAULT;
        }
        for (String tag : parseByWeight(header)) {
            Locale matched = matchSupported(tag);
            if (matched != null) {
                return matched;
            }
        }
        return DEFAULT;
    }

    /** 按标准语法拆分 language-range，q 权重降序、同权重保出现序。 */
    private List<String> parseByWeight(String header) {
        record Range(String tag, double q, int order) {
        }
        List<Range> ranges = new ArrayList<>();
        int order = 0;
        for (String part : header.split(",")) {
            order++;
            String[] seg = part.strip().split(";q=", 2);
            String tag = seg[0].strip();
            if (tag.isEmpty() || tag.equals("*")) {
                continue;
            }
            double q = 1.0;
            if (seg.length == 2) {
                try {
                    q = Double.parseDouble(seg[1].strip());
                } catch (NumberFormatException e) {
                    q = 0.0; // 非法 q 视为不可接受
                }
            }
            if (q > 0) {
                ranges.add(new Range(tag, q, order));
            }
        }
        ranges.sort((a, b) -> {
            int byQ = Double.compare(b.q, a.q);
            return byQ != 0 ? byQ : Integer.compare(a.order, b.order);
        });
        return ranges.stream().map(Range::tag).toList();
    }

    /**
     * 语言别名与前缀匹配：{@code zh-Hant/zh-TW/zh-HK/zh-MO → zh-HK}，其余 {@code zh* → zh-CN}；
     * {@code en* → en-US}；其余语言按精确段匹配（es→es-ES、pt→pt-BR、ru→ru-RU、th→th-TH）；
     * 不支持的语言返回 null（由调用方回落 en-US）。
     */
    private Locale matchSupported(String tag) {
        String lower = tag.toLowerCase(Locale.ROOT);
        if (lower.startsWith("zh")) {
            boolean hant = lower.startsWith("zh-hant") || lower.startsWith("zh-tw")
                    || lower.startsWith("zh-hk") || lower.startsWith("zh-mo") || lower.startsWith("zh-hk");
            return Locale.forLanguageTag(hant ? "zh-HK" : "zh-CN");
        }
        if (lower.startsWith("en")) {
            return Locale.forLanguageTag("en-US");
        }
        for (String supported : SUPPORTED) {
            String sup = supported.toLowerCase(Locale.ROOT);
            if (lower.equals(sup) || lower.startsWith(sup + "-")) {
                return Locale.forLanguageTag(supported);
            }
        }
        // 纯语言段：es / pt / ru / th
        String lang = lower.split("-")[0];
        return switch (lang) {
            case "es" -> Locale.forLanguageTag("es-ES");
            case "pt" -> Locale.forLanguageTag("pt-BR");
            case "ru" -> Locale.forLanguageTag("ru-RU");
            case "th" -> Locale.forLanguageTag("th-TH");
            default -> null;
        };
    }
}
