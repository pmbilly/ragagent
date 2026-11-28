package com.ragagent.model.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.llm.api.ModelRuntimeCode;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * model-runtime 业务码的七语种渲染：厂商名作为参数，旧对外码保持不变。
 */
class ModelRuntimeErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(ModelRuntimeCode.class, ModelRuntimeCode.values());
        ErrorResponseCodeMapper.registerAll(ModelRuntimeCode.values(),
                c -> ((ModelRuntimeCode) c).legacyResponseCode());
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
    }

    private static String render(ModelRuntimeCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void apiKeyRequiredRendersProviderNameInSevenLanguages() {
        assertEquals("API key is required for OpenAI provider",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "en-US", "OpenAI provider"));
        assertEquals("OpenAI provider 需要 API 密钥",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "zh-CN", "OpenAI provider"));
        assertEquals("OpenAI provider 需要 API 金鑰",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "zh-HK", "OpenAI provider"));
        assertEquals("se requiere una clave de API para OpenAI provider",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "es-ES", "OpenAI provider"));
        assertEquals("é necessária uma chave de API para OpenAI provider",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "pt-BR", "OpenAI provider"));
        assertEquals("для OpenAI provider требуется API-ключ",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "ru-RU", "OpenAI provider"));
        assertEquals("ต้องใช้คีย์ API สำหรับ OpenAI provider",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "th-TH", "OpenAI provider"));
        // 不支持的语言回落 en-US
        assertEquals("API key is required for OpenAI provider",
                render(ModelRuntimeCode.API_KEY_REQUIRED, "fr-FR", "OpenAI provider"));
    }

    @Test
    void legacyResponseCodesStayUnchanged() {
        assertEquals(1000, ModelRuntimeCode.API_KEY_REQUIRED.legacyResponseCode());
        assertEquals(1000, ModelRuntimeCode.CHAT_SOURCE_UNSUPPORTED.legacyResponseCode());
        assertEquals(1007, ModelRuntimeCode.REQUEST_SEND_FAILED.legacyResponseCode());
        assertEquals(1007, ModelRuntimeCode.PROVIDER_REQUEST_FAILED.legacyResponseCode());
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(),
                ErrorResponseCodeMapper.legacyCodeOf(ModelRuntimeCode.API_KEY_REQUIRED, 400));
    }

    @Test
    void providerRequestFailureDoesNotExposeUpstreamBody() {
        String text = render(ModelRuntimeCode.PROVIDER_REQUEST_FAILED, "en-US");
        assertEquals("model provider request failed", text);
    }
}
