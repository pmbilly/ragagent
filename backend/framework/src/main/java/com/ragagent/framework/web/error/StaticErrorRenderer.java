package com.ragagent.framework.web.error;

import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 过滤器/拦截器等**非 MVC 出口**的渲染支撑：Spring 装配时装入唯一 renderer 与
 * 请求 Locale 解析器，静态写出点按请求头渲染业务码文案。
 *
 * <p>只在无法抛出 {@code BizException}（无 Handler/Advice）的出口使用；
 * 控制器与服务一律走 {@code BizException.of} + 全局处理器。未装配时回落到
 * 业务码 key（测试期显式装配，生产启动即注入）。</p>
 */
@Component
public class StaticErrorRenderer {

    private static volatile ErrorMessageRenderer renderer;
    private static volatile ErrorLocaleResolver localeResolver;

    public StaticErrorRenderer(ErrorMessageRenderer renderer, ErrorLocaleResolver localeResolver) {
        StaticErrorRenderer.renderer = renderer;
        StaticErrorRenderer.localeResolver = localeResolver;
    }

    /** 按请求 Accept-Language 渲染业务码文案（无装配时回落 key）。 */
    public static String render(DomainCode code, HttpServletRequest request, Object... args) {
        ErrorMessageRenderer r = renderer;
        if (r == null) {
            return code.messageKey();
        }
        ErrorLocaleResolver resolver = localeResolver;
        Locale locale = resolver == null ? Locale.US : resolver.resolve(request);
        return r.render(code.code(), locale, args);
    }

    /** 显式 en-US 渲染（测试/后台诊断用）。 */
    public static String renderEnglish(DomainCode code, Object... args) {
        ErrorMessageRenderer r = renderer;
        return r == null ? code.messageKey() : r.render(code.code(), Locale.US, args);
    }
}
