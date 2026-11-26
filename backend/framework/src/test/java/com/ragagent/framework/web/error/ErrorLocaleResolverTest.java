package com.ragagent.framework.web.error;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 错误响应 Locale 解析：方案 §4.4 全表 + 系统 Locale 干扰。 */
class ErrorLocaleResolverTest {

    private final ErrorLocaleResolver resolver = new ErrorLocaleResolver();
    private Locale originalDefault;

    @BeforeEach
    void saveDefault() {
        originalDefault = Locale.getDefault();
    }

    @AfterEach
    void restoreDefault() {
        Locale.setDefault(originalDefault);
    }

    private String tagOf(String header) {
        return resolver.resolveHeader(header).toLanguageTag();
    }

    @Test
    void blankOrMissingFallsBackToEnUs() {
        assertEquals("en-US", tagOf(null));
        assertEquals("en-US", tagOf(""));
        assertEquals("en-US", tagOf("   "));
        assertEquals("en-US", tagOf("garbage-not-a-language"));
    }

    @Test
    void chineseVariants() {
        assertEquals("zh-CN", tagOf("zh-CN,zh;q=0.9"));
        assertEquals("zh-HK", tagOf("zh-HK"));
        assertEquals("zh-HK", tagOf("zh-Hant"));
        assertEquals("zh-HK", tagOf("zh-TW"));
        assertEquals("zh-CN", tagOf("zh"));
        assertEquals("zh-CN", tagOf("zh-SG"));
    }

    @Test
    void englishVariants() {
        assertEquals("en-US", tagOf("en-US,en;q=0.8"));
        assertEquals("en-US", tagOf("en-GB"));
        assertEquals("en-US", tagOf("en"));
    }

    @Test
    void otherSupportedLanguages() {
        assertEquals("es-ES", tagOf("es-ES"));
        assertEquals("es-ES", tagOf("es"));
        assertEquals("es-ES", tagOf("es-MX"));
        assertEquals("pt-BR", tagOf("pt-BR"));
        assertEquals("pt-BR", tagOf("pt"));
        assertEquals("ru-RU", tagOf("ru-RU"));
        assertEquals("ru-RU", tagOf("ru"));
        assertEquals("th-TH", tagOf("th-TH"));
        assertEquals("th-TH", tagOf("th"));
    }

    @Test
    void unsupportedLanguageFallsBackToEnUs() {
        assertEquals("en-US", tagOf("fr-FR"));
        assertEquals("en-US", tagOf("de-DE,fr;q=0.9"));
    }

    @Test
    void qWeightsDecide() {
        // 权重高者胜（即使出现晚）
        assertEquals("zh-CN", tagOf("fr;q=0.1,zh-CN;q=0.9"));
        // 同权重保出现序
        assertEquals("zh-CN", tagOf("zh-CN;q=0.8,es;q=0.8"));
        // 不支持的高权重语言被跳过，落到支持的低权重语言
        assertEquals("ru-RU", tagOf("fr;q=1.0,ru;q=0.2"));
        // q=0 视为不可接受
        assertEquals("en-US", tagOf("zh-CN;q=0"));
    }

    @Test
    void serverDefaultLocaleDoesNotLeak() {
        // 服务器默认中文/泰文时，无头请求仍回落 en-US（关系统回落）
        for (String tag : new String[] {"zh", "ru", "th", "es"}) {
            Locale.setDefault(Locale.forLanguageTag(tag));
            assertEquals("en-US", tagOf(null));
            assertEquals("en-US", tagOf(""));
        }
    }
}
