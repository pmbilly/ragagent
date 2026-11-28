package com.ragagent.framework.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.web.error.MessageSourceErrorRenderer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * B1 纵向验证：FrameworkCode 注册 → 业务码派生 key → 七语种渲染 →
 * AppError/BizException 新工厂迁移期对外旧码不变。
 */
class FrameworkCodeRenderTest {

    private static ErrorMessageRenderer renderer;

    @BeforeAll
    static void setUp() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
        renderer = new MessageSourceErrorRenderer(source);
    }

    @AfterAll
    static void cleanup() {
        CodeCache.resetForTests();
        ErrorResponseCodeMapper.resetForTests();
    }

    private static final List<Locale> SEVEN = List.of(
            Locale.forLanguageTag("zh-CN"), Locale.forLanguageTag("zh-HK"),
            Locale.forLanguageTag("en-US"), Locale.forLanguageTag("es-ES"),
            Locale.forLanguageTag("pt-BR"), Locale.forLanguageTag("ru-RU"),
            Locale.forLanguageTag("th-TH"));

    @Test
    void everyFrameworkCodeRendersInSevenLocales() {
        for (FrameworkCode code : FrameworkCode.values()) {
            for (Locale locale : SEVEN) {
                String text = renderer.render(code.code(), locale);
                assertNotNull(text);
                assertFalse(text.isBlank(), () -> code + " blank text in " + locale);
                assertNotEquals(code.messageKey(), text,
                        () -> code + " rendered the key itself in " + locale);
            }
        }
    }

    @Test
    void explicitEnUsMatchesDefaultBundle() {
        String fromExplicit = renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.forLanguageTag("en-US"));
        String fromDefault = renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.ROOT);
        assertEquals(fromDefault, fromExplicit);
        assertEquals("Resource not found", fromExplicit);
    }

    @Test
    void requestedLanguageWins() {
        assertEquals("资源不存在",
                renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.forLanguageTag("zh-CN")));
        assertEquals("資源不存在",
                renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.forLanguageTag("zh-HK")));
        assertEquals("Ресурс не найден",
                renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.forLanguageTag("ru-RU")));
        assertEquals("ไม่พบทรัพยากร",
                renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.forLanguageTag("th-TH")));
    }

    @Test
    void serverDefaultLocaleDoesNotAffectDefaultLookup() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("zh"));
            assertEquals("Resource not found",
                    renderer.render(FrameworkCode.NOT_FOUND.code(), Locale.ROOT));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void utf8ResourcesSurvivePropertiesReading() {
        // ResourceBundleMessageSource 走 Control 的 UTF-8 读取；俄文/泰文不得成乱码
        String ru = renderer.render(FrameworkCode.INTERNAL_SERVER.code(), Locale.forLanguageTag("ru-RU"));
        byte[] bytes = ru.getBytes(StandardCharsets.UTF_8);
        assertEquals(ru, new String(bytes, StandardCharsets.UTF_8));
        assertTrue(ru.contains("ошибка"));
    }

    @Test
    void appErrorOfCarriesBusinessCode() {
        AppError error = AppError.of(FrameworkCode.NOT_FOUND, 404);
        assertEquals(FrameworkCode.NOT_FOUND.code(), error.code());
        assertEquals(1001001004, error.businessCode());
        assertEquals("code_1001001004", error.messageKey());
        assertEquals(404, error.httpCode());
        assertTrue(error.hasBusinessCode());
    }

    @Test
    void bizExceptionOfKeepsWirePrefix() {
        BizException ex = BizException.of(FrameworkCode.CONFLICT, 409);
        // wire 前缀契约：error code: <业务码>, error message: <文案>
        assertTrue(ex.getMessage().startsWith("error code: " + FrameworkCode.CONFLICT.code() + ", error message: "));
        assertTrue(ex.hasBusinessCode());
        assertEquals(1001001006, ex.appError().businessCode());
    }

    @Test
    void rendererWireTextLocalizesOnlyMessage() {
        BizException biz = BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        String zh = renderer.wireText(biz, Locale.forLanguageTag("zh-CN"));
        assertEquals("error code: " + FrameworkCode.UNAUTHORIZED.code() + ", error message: 请先登录", zh);
        String en = renderer.wireText(biz, Locale.forLanguageTag("en-US"));
        assertEquals("error code: " + FrameworkCode.UNAUTHORIZED.code() + ", error message: Please sign in first", en);
    }

    @Test
    void unregisteredCodeFailsFast() {
        assertThrows(IllegalStateException.class,
                () -> renderer.render(1999999999, Locale.ENGLISH));
    }

    @Test
    void legacyErrorsBypassRenderer() {
        // 旧纯文案错误不经渲染（迁移期双轨）
        AppError legacy = AppError.notFound("Knowledge base not found");
        assertFalse(legacy.hasBusinessCode());
        assertEquals("Knowledge base not found", renderer.render(legacy, Locale.forLanguageTag("zh-CN")));
    }
}
