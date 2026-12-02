package com.ragagent.model.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.model.domain.Model;
import com.ragagent.model.repository.ModelRepository;
import com.ragagent.model.repository.ModelUsageRepository;
import com.ragagent.modelruntime.api.ModelConfigDraft;
import com.ragagent.modelruntime.api.ModelConfigValidator;
import com.ragagent.modelruntime.api.ModelParameters;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 保存路径必须经过结构校验；校验失败不得落库。
 */
class ModelServiceConfigValidationTest {

    private final ModelRepository modelRepo = mock(ModelRepository.class);
    private final ModelUsageRepository usageRepo = mock(ModelUsageRepository.class);
    private final TenantConfigLookup tenantConfigLookup = mock(TenantConfigLookup.class);
    private final ModelConfigValidator validator = mock(ModelConfigValidator.class);
    private final ModelService service = new ModelService(
            modelRepo, usageRepo, tenantConfigLookup, validator);

    private static Model model(Long id) {
        Model m = new Model();
        m.setId(id);
        m.setCode("model-" + id);
        m.setName("gpt-4");
        m.setType("KnowledgeQA");
        m.setSource("remote");
        ModelParameters p = new ModelParameters();
        p.setProvider("openai");
        p.setBaseUrl("https://api.openai.com/v1");
        m.setParameters(p);
        return m;
    }

    @Test
    void createPassesDraftAndBlocksInsertWhenInvalid() {
        doThrow(BizException.of(com.ragagent.framework.error.FrameworkCode.BAD_REQUEST, 400))
                .when(validator).validate(any());

        assertThrows(BizException.class, () -> service.createModel(model(1L)));

        ArgumentCaptor<ModelConfigDraft> draft = ArgumentCaptor.forClass(ModelConfigDraft.class);
        verify(validator).validate(draft.capture());
        assertEquals("openai", draft.getValue().provider());
        assertEquals("https://api.openai.com/v1", draft.getValue().baseUrl());
        assertEquals("gpt-4", draft.getValue().modelName());
        verify(modelRepo, never()).insert(any());
    }

    @Test
    void updateBlocksWriteWhenInvalid() {
        when(modelRepo.findVisible(0L, 1L)).thenReturn(model(1L));
        doThrow(BizException.of(com.ragagent.framework.error.FrameworkCode.BAD_REQUEST, 400)).when(validator).validate(any());

        assertThrows(BizException.class, () -> service.updateModel(model(1L)));

        verify(modelRepo, never()).updateById(any());
    }

    @Test
    void credentialUpdateBlocksWriteWhenInvalid() {
        Model existing = model(1L);
        when(modelRepo.findVisible(0L, 1L)).thenReturn(existing);
        doThrow(BizException.of(com.ragagent.framework.error.FrameworkCode.BAD_REQUEST, 400)).when(validator).validate(any());

        assertThrows(BizException.class,
                () -> service.updateModelCredentials("1", "sk-new", null));

        verify(modelRepo, never()).updateById(any());
    }
}
