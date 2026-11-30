package com.ragagent.modelruntime.provider;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ExtraFieldConfig;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import org.junit.jupiter.api.Test;

/**
 * 各厂商的 ValidateConfig / Info 校验测试。
 * 校验文案逐字断言。
 */
class ProviderValidationTest {

    private static Config config(String apiKey, String modelName) {
        return new Config(null, "", apiKey, modelName, "", null);
    }

    private static int codeOf(BizException e) {
        return e.appError().businessCode();
    }

    // ---------------- Anthropic ----------------

    @Test
    void anthropicProviderValidation() {
        AnthropicProvider p = new AnthropicProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("sk-ant-test", "claude-sonnet-4-5")));

        BizException missingKey = assertThrows(BizException.class,
                () -> p.validateConfig(config("", "claude-sonnet-4-5")));
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(), codeOf(missingKey));

        ProviderInfo info = p.info();
        assertEquals(ProviderName.ANTHROPIC, info.name());
        assertEquals(ProviderBaseURLs.ANTHROPIC_BASE_URL, info.getDefaultURL(ModelType.KNOWLEDGE_QA));
        assertTrue(info.modelTypes().contains(ModelType.KNOWLEDGE_QA));
        assertTrue(info.requiresAuth());
    }

    // ---------------- OpenAI ----------------

    @Test
    void openAiProviderValidation() {
        OpenAIProvider p = new OpenAIProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("sk-test", "gpt-4")));

        BizException missingKey = assertThrows(BizException.class,
                () -> p.validateConfig(config("", "gpt-4")));
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(), codeOf(missingKey));

        BizException missingModel = assertThrows(BizException.class,
                () -> p.validateConfig(config("sk-test", "")));
        assertEquals(ModelRuntimeCode.MODEL_NAME_REQUIRED.code(), codeOf(missingModel));
    }

    // ---------------- Aliyun ----------------

    @Test
    void aliyunProviderValidation() {
        AliyunProvider p = new AliyunProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("sk-test", "qwen-max")));

        ProviderInfo info = p.info();
        assertEquals(ProviderName.ALIYUN, info.name());
        assertTrue(info.modelTypes().contains(ModelType.KNOWLEDGE_QA));
        assertTrue(info.modelTypes().contains(ModelType.EMBEDDING));
        assertTrue(info.modelTypes().contains(ModelType.RERANK));
    }

    // ---------------- MiniMax ----------------

    @Test
    void miniMaxProviderValidation() {
        MiniMaxProvider p = new MiniMaxProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("test-key", "MiniMax-M2.7")));

        BizException missingKey = assertThrows(BizException.class,
                () -> p.validateConfig(config("", "MiniMax-M2.7")));
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(), codeOf(missingKey));

        BizException missingModel = assertThrows(BizException.class,
                () -> p.validateConfig(config("test-key", "")));
        assertEquals(ModelRuntimeCode.MODEL_NAME_REQUIRED.code(), codeOf(missingModel));

        ProviderInfo info = p.info();
        assertEquals(ProviderName.MINIMAX, info.name());
        assertEquals("MiniMax", info.displayName());
        assertTrue(info.modelTypes().contains(ModelType.KNOWLEDGE_QA));
        assertTrue(info.requiresAuth());
        assertTrue(info.description().contains("M2.7"));
    }

    // ---------------- Zhipu ----------------

    @Test
    void zhipuProviderValidation() {
        ZhipuProvider p = new ZhipuProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("test-key", "glm-4")));

        ProviderInfo info = p.info();
        assertEquals(ProviderName.ZHIPU, info.name());
        assertEquals(ProviderBaseURLs.ZHIPU_CHAT_BASE_URL, info.getDefaultURL(ModelType.KNOWLEDGE_QA));
        assertEquals(ProviderBaseURLs.ZHIPU_EMBEDDING_BASE_URL, info.getDefaultURL(ModelType.EMBEDDING));
    }

    // ---------------- Requesty ----------------

    @Test
    void requestyProviderValidation() {
        RequestyProvider p = new RequestyProvider();

        assertDoesNotThrow(() -> p.validateConfig(config("test-key", "openai/gpt-4o-mini")));

        BizException missingKey = assertThrows(BizException.class,
                () -> p.validateConfig(config("", "openai/gpt-4o-mini")));
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(), codeOf(missingKey));

        ProviderInfo info = p.info();
        assertEquals(ProviderName.REQUESTY, info.name());
        assertEquals("Requesty", info.displayName());
        assertEquals(ProviderBaseURLs.REQUESTY_BASE_URL, info.getDefaultURL(ModelType.KNOWLEDGE_QA));
        assertEquals(ProviderBaseURLs.REQUESTY_BASE_URL, info.getDefaultURL(ModelType.EMBEDDING));
        assertTrue(info.modelTypes().contains(ModelType.KNOWLEDGE_QA));
        assertTrue(info.requiresAuth());
    }

    // ---------------- 其余厂商的校验顺序（baseURL → key → model） ----------------

    /** LongCatProvider/MoonshotProvider/QiniuProvider 等：baseURL 缺失先报 base URL */
    @Test
    void providersWithBaseUrlCheckReportItFirst() {
        for (Provider p : new Provider[]{new LongCatProvider(), new MoonshotProvider(),
                new QiniuProvider(), new GPUStackProvider(), new ModelScopeProvider(),
                new QianfanProvider()}) {
            BizException e = assertThrows(BizException.class,
                    () -> p.validateConfig(config("k", "m")), p.info().name().value());
            assertEquals(ModelRuntimeCode.BASE_URL_REQUIRED.code(), codeOf(e),
                    p.info().name() + " 应先报 base URL");
        }
    }

    /** AzureOpenAIProvider：五项检验顺序 baseURL 最后（key → model → baseURL） */
    @Test
    void azureOpenAiValidation() {
        AzureOpenAIProvider p = new AzureOpenAIProvider();
        BizException e = assertThrows(BizException.class,
                () -> p.validateConfig(new Config(null, "", "k", "gpt-4o", "", null)));
        assertEquals(ModelRuntimeCode.AZURE_ENDPOINT_REQUIRED.code(), codeOf(e));

        assertDoesNotThrow(() -> p.validateConfig(
                new Config(null, "https://res.openai.azure.com", "k", "gpt-4o", "", null)));

        ProviderInfo info = p.info();
        assertEquals(1, info.extraFields().size());
        ExtraFieldConfig apiVersion = info.extraFields().get(0);
        assertEquals("api_version", apiVersion.key());
        assertEquals("API Version", apiVersion.label());
        assertEquals("2024-10-21", apiVersion.defaultValue());
        assertEquals("https://{resource}.openai.azure.com", info.getDefaultURL(ModelType.KNOWLEDGE_QA));
    }
}
