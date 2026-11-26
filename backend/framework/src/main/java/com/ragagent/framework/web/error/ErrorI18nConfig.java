package com.ragagent.framework.web.error;

import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.error.FrameworkCode;
import java.nio.charset.StandardCharsets;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * 错误文案 i18n 装配：两组 basename（framework 通用 + app 业务域）合并进一个
 * {@link MessageSource}（bean 名刻意避开 Spring 约定的 {@code messageSource}，
 * 不劫持 Bean Validation / spring.messages 自动配置），供 {@link ErrorMessageRenderer} 使用。
 *
 * <p>资源规则：UTF-8；{@code fallbackToSystemLocale=false}（默认回落 en-US，
 * 不受服务器语言影响）；禁用 {@code useCodeAsDefaultMessage}（缺 key 必须显式暴露给防御分支）。
 * 当前仓库无 furnace，用 Spring 原生 basename 配置（偏离记录见
 * {@code docs/internal/plans/error-i18n-baseline/README.md} 偏离表）。</p>
 *
 * <p>framework 自身业务码在此注册（幂等）；业务域由组合根 {@code ErrorCodeWiring} 注册，
 * 重复数字码启动即失败。注册放构造 {@link ErrorMessageRenderer} 的同一处，
 * 保证「渲染器可用 ⇔ framework 码已注册」无第二时序。</p>
 */
@Configuration
public class ErrorI18nConfig {

    /** 双 basename 资源的唯一构造点：{@code @Bean} 与无 Spring 的测试夹具共用。 */
    public static ResourceBundleMessageSource defaultErrorMessageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("i18n/messages", "i18n/app-messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        return source;
    }

    @Bean
    public MessageSource errorMessageSource() {
        return defaultErrorMessageSource();
    }

    @Bean
    public ErrorMessageRenderer errorMessageRenderer(MessageSource errorMessageSource) {
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
        return new MessageSourceErrorRenderer(errorMessageSource);
    }
}
