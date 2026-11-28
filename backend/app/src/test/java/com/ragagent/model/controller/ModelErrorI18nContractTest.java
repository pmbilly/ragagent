package com.ragagent.model.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.model.api.ModelCode;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.vectorstore.api.VectorStoreCode;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * model / vectorstore / retrieval 三域业务码的七语种渲染与旧对外码对账。
 */
class ModelErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        register(ModelCode.class, ModelCode.values(), c -> ((ModelCode) c).legacyResponseCode());
        register(VectorStoreCode.class, VectorStoreCode.values(),
                c -> ((VectorStoreCode) c).legacyResponseCode());
        register(RetrievalCode.class, RetrievalCode.values(),
                c -> ((RetrievalCode) c).legacyResponseCode());
        register(FrameworkCode.class, FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
    }

    private static void register(Class<?> owner, com.ragagent.framework.error.DomainCode[] codes,
                                 java.util.function.ToIntFunction<com.ragagent.framework.error.DomainCode> legacy) {
        CodeCache.register(owner, codes);
        ErrorResponseCodeMapper.registerAll(codes, legacy);
    }

    private static String render(com.ragagent.framework.error.DomainCode code, String language,
                                 Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void modelInUseRendersArgumentsAndKeepsLegacyCode() {
        String en = render(ModelCode.MODEL_IN_USE, "en-US", "2 knowledge base(s)");
        assertEquals("model is used by 2 knowledge base(s); reconfigure or remove those references before deleting", en);
        String zh = render(ModelCode.MODEL_IN_USE, "zh-CN", "2 knowledge base(s)");
        assertTrue(zh.contains("2 knowledge base(s)"), zh);
        assertEquals(2300, ModelCode.MODEL_IN_USE.legacyResponseCode());
    }

    @Test
    void ssrfGuidanceIsPreserved() {
        String zh = render(ModelCode.SSRF_BLOCKED, "zh-CN", "Base URL");
        assertTrue(zh.contains("SSRF_WHITELIST_EXTRA"), zh);
        String en = render(ModelCode.SSRF_BLOCKED, "en-US", "Base URL");
        assertTrue(en.contains("SSRF_WHITELIST_EXTRA"), en);
    }

    @Test
    void vectorStoreValidationKeepsValidationLegacyCode() {
        assertEquals("不支持的引擎类型：sqlite",
                render(VectorStoreCode.ENGINE_TYPE_UNSUPPORTED, "zh-CN", "sqlite"));
        assertEquals(1010, VectorStoreCode.ENGINE_TYPE_UNSUPPORTED.legacyResponseCode());
        assertEquals("仍有 3 个知识库绑定该向量库；请先解绑或删除后再移除",
                render(VectorStoreCode.STILL_BOUND, "zh-CN", "3"));
    }

    @Test
    void retrievalKeepsDedicatedLegacyCodes() {
        assertEquals(2200, RetrievalCode.STORE_BINDING_UNAVAILABLE.legacyResponseCode());
        assertEquals(2201, RetrievalCode.STORE_UNAVAILABLE.legacyResponseCode());
        assertEquals("vector store bound to the knowledge base is not available",
                render(RetrievalCode.STORE_BINDING_UNAVAILABLE, "en-US"));
        assertEquals("知识库绑定的向量库不可用",
                render(RetrievalCode.STORE_BINDING_UNAVAILABLE, "zh-CN"));
        assertEquals(RetrievalCode.STORE_BINDING_UNAVAILABLE.code(),
                ErrorResponseCodeMapper.legacyCodeOf(RetrievalCode.STORE_BINDING_UNAVAILABLE, 400));
    }
}
