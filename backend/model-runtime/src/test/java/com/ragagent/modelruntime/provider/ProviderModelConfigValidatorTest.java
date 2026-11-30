package com.ragagent.modelruntime.provider;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelConfigDraft;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import org.junit.jupiter.api.Test;

/**
 * 保存期结构校验：厂商规则复用、未知 provider 放行、空输入安全。
 */
class ProviderModelConfigValidatorTest {

    private final ProviderModelConfigValidator validator = new ProviderModelConfigValidator();

    @Test
    void openAiRequiresApiKeyAndModelName() {
        BizException missingKey = assertThrows(BizException.class,
                () -> validator.validate(new ModelConfigDraft("openai", "", "", "gpt-4")));
        assertEquals(ModelRuntimeCode.API_KEY_REQUIRED.code(), missingKey.appError().businessCode());

        BizException missingModel = assertThrows(BizException.class,
                () -> validator.validate(new ModelConfigDraft("openai", "", "sk-test", "")));
        assertEquals(ModelRuntimeCode.MODEL_NAME_REQUIRED.code(), missingModel.appError().businessCode());

        assertDoesNotThrow(() -> validator.validate(
                new ModelConfigDraft("openai", "", "sk-test", "gpt-4")));
    }

    @Test
    void genericRequiresBaseUrl() {
        BizException missingBaseUrl = assertThrows(BizException.class,
                () -> validator.validate(new ModelConfigDraft("generic", "", "", "m")));
        assertEquals(ModelRuntimeCode.BASE_URL_REQUIRED.code(), missingBaseUrl.appError().businessCode());
    }

    @Test
    void unknownOrLocalProviderHasNoVendorRules() {
        assertDoesNotThrow(() -> validator.validate(new ModelConfigDraft("", "", "", "")));
        assertDoesNotThrow(() -> validator.validate(
                new ModelConfigDraft("ollama", "", "", "qwen2.5:7b")));
        assertDoesNotThrow(() -> validator.validate(null));
    }
}
