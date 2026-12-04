package com.ragagent.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.web.error.ErrorI18nConfig;
import com.ragagent.framework.web.error.MessageSourceErrorRenderer;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 业务码完整性：全部域枚举已注册，且每个业务码都能取到七语种文案（默认 en-US + 六语种）。
 */
class DomainCodeMessagesTest {

    private static final List<Locale> SEVEN = List.of(
            Locale.ROOT, Locale.forLanguageTag("en-US"), Locale.forLanguageTag("zh-CN"),
            Locale.forLanguageTag("zh-HK"), Locale.forLanguageTag("es-ES"),
            Locale.forLanguageTag("pt-BR"), Locale.forLanguageTag("ru-RU"),
            Locale.forLanguageTag("th-TH"));

    @BeforeAll
    static void registerAllDomains() {
        ErrorCodeWiring wiring = new ErrorCodeWiring();
        assertNotNull(wiring);
    }

    @Test
    void everyRegisteredCodeRendersInAllLocales() {
        MessageSourceErrorRenderer renderer =
                new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource());
        List<Integer> codes = CodeCache.registeredCodes();
        assertFalse(codes.isEmpty(), "业务码注册表不得为空");
        for (int code : codes) {
            for (Locale locale : SEVEN) {
                String text = renderer.render(code, locale);
                assertNotNull(text, () -> code + " 无文案 key（" + locale + "）");
                assertFalse(text.isBlank(), () -> code + " 文案为空（" + locale + "）");
                assertNotEquals("code_" + code, text,
                        () -> code + " 缺少资源 key（" + locale + "）");
            }
        }
        assertTrue(codes.size() > 900, () -> "注册业务码数量异常：" + codes.size());
    }

    @Test
    void explicitEnUsEqualsDefaultBundle() {
        MessageSourceErrorRenderer renderer =
                new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource());
        Locale enUs = Locale.forLanguageTag("en-US");
        for (int code : CodeCache.registeredCodes()) {
            String byDefault = renderer.render(code, Locale.ROOT);
            String explicit = renderer.render(code, enUs);
            assertNotNull(byDefault, () -> code + " 默认英文为空");
            assertEquals(byDefault, explicit,
                    () -> code + " 显式 en-US 与默认 bundle 文案不一致");
        }
    }
}
