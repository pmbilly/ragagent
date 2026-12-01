package com.ragagent.knowledge.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.service.access.ChunkAccessGuard;
import com.ragagent.knowledge.service.access.KnowledgeAccessGuard;
import com.ragagent.knowledge.service.base.KnowledgeBaseCommandService;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.document.DocumentImportService;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import com.ragagent.knowledge.service.enrichment.KnowledgeSummaryService;
import com.ragagent.knowledge.service.faq.FaqEntryCommandService;
import com.ragagent.knowledge.service.faq.FaqEntryQueryService;
import com.ragagent.knowledge.service.faq.FaqImportService;
import com.ragagent.knowledge.service.management.KnowledgeBatchOpsService;
import com.ragagent.knowledge.service.management.KnowledgeCloneService;
import com.ragagent.knowledge.service.management.KnowledgeFileService;
import com.ragagent.knowledge.service.management.KnowledgeFolderService;
import com.ragagent.knowledge.service.management.KnowledgeParseService;
import com.ragagent.knowledge.service.query.KnowledgeSpanService;
import com.ragagent.knowledge.support.access.KnowledgeRouteGuards;
import com.ragagent.retrieval.api.HybridSearchPort;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * knowledge 域错误 i18n 纵向契约：业务码错误在写出边界按请求语言渲染，
 * 对外响应码（含 2200 专用码）与 {@code @ApiResult} 信封形态保持不变。
 */
class KnowledgeErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(KnowledgeCode.class, KnowledgeCode.values());
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
    }

    private static MockMvc mvc(Object... controllers) {
        GlobalExceptionHandler handler = ErrorHandlerTestFixtures.handler();
        var builder = MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(handler, new ApiResultAdvice())
                .addInterceptors(new ApiResultInterceptor());
        return builder.build();
    }

    private static String body(MockMvc mockMvc, int status, String language,
                               org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req)
            throws Exception {
        if (language != null) {
            req.header("Accept-Language", language);
        }
        MvcResult result = mockMvc.perform(req).andReturn();
        assertEquals(status, result.getResponse().getStatus());
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static FaqController faqController() {
        FaqEntryQueryService query = mock(FaqEntryQueryService.class);
        when(query.getEntry(anyString(), anyLong()))
                .thenThrow(BizException.of(KnowledgeCode.FAQ_ENTRY_NOT_FOUND, 404));
        return new FaqController(query, mock(FaqEntryCommandService.class),
                mock(FaqImportService.class), mock(ChunkAccessGuard.class));
    }

    @Test
    void faqEntryNotFoundRendersSevenLanguagesWithLegacyCode() throws Exception {
        MockMvc mockMvc = mvc(faqController());
        String path = "/api/admin/v1/knowledge-bases/kb-1/faq/entries/5";

        assertEquals("{\"code\":1001010103,\"message\":\"FAQ entry not found\",\"data\":null}",
                body(mockMvc, 404, null, get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"FAQ 条目不存在\",\"data\":null}",
                body(mockMvc, 404, "zh-CN", get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"FAQ 條目不存在\",\"data\":null}",
                body(mockMvc, 404, "zh-HK", get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"Entrada FAQ no encontrada\",\"data\":null}",
                body(mockMvc, 404, "es-ES", get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"Entrada FAQ não encontrada\",\"data\":null}",
                body(mockMvc, 404, "pt-BR", get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"Запись FAQ не найдена\",\"data\":null}",
                body(mockMvc, 404, "ru-RU", get(path)));
        assertEquals("{\"code\":1001010103,\"message\":\"ไม่พบรายการ FAQ\",\"data\":null}",
                body(mockMvc, 404, "th-TH", get(path)));
        // 不支持的语言回落 en-US
        assertEquals("{\"code\":1001010103,\"message\":\"FAQ entry not found\",\"data\":null}",
                body(mockMvc, 404, "fr-FR", get(path)));
    }

    @Test
    void pageValidationKeepsGenericBadRequestCode() throws Exception {
        KnowledgeController controller = new KnowledgeController(
                mock(DocumentImportService.class), mock(DocumentQueryService.class),
                mock(KnowledgeFolderService.class), mock(KnowledgeSpanService.class),
                mock(KnowledgeSummaryService.class), mock(KnowledgeFileService.class),
                mock(KnowledgeParseService.class), mock(KnowledgeRecycleService.class),
                mock(KnowledgeBatchOpsService.class), mock(KnowledgeRouteGuards.class),
                mock(SsrfGuard.class));
        MockMvc mockMvc = mvc(controller);

        assertEquals("{\"code\":1001010038,\"message\":\"page must be at least 1\",\"data\":null}",
                body(mockMvc, 400, null,
                        get("/api/admin/v1/knowledge-bases/kb-1/knowledge").param("page", "0")));
        assertEquals("{\"code\":1001010038,\"message\":\"page 必须大于等于 1\",\"data\":null}",
                body(mockMvc, 400, "zh-CN",
                        get("/api/admin/v1/knowledge-bases/kb-1/knowledge").param("page", "0")));
    }

    @Test
    void vectorStoreBindingKeepsDedicatedLegacyCode() throws Exception {
        KnowledgeBaseCommandService commandService = mock(KnowledgeBaseCommandService.class);
        when(commandService.createKnowledgeBase(any(KnowledgeBase.class)))
                .thenThrow(BizException.of(KnowledgeCode.VECTOR_STORE_BINDING_INVALID, 400));
        KnowledgeBaseController controller = new KnowledgeBaseController(
                mock(KnowledgeBaseQueryService.class), commandService,
                mock(KnowledgeCloneService.class), mock(KnowledgeBatchOpsService.class),
                mock(KnowledgeAccessGuard.class), mock(HybridSearchPort.class));
        MockMvc mockMvc = mvc(controller);

        assertEquals("{\"code\":1001010018,\"message\":\"vector store not found\",\"data\":null}",
                body(mockMvc, 400, null, post("/api/admin/v1/knowledge-bases")));
        assertEquals("{\"code\":1001010018,\"message\":\"向量库不存在\",\"data\":null}",
                body(mockMvc, 400, "zh-CN", post("/api/admin/v1/knowledge-bases")));
    }

    @Test
    void wireTextPrefixKeepsLegacyResponseCode() {
        BizException ex = BizException.of(KnowledgeCode.FAQ_ENTRY_NOT_FOUND, 404);
        assertTrue(ex.getMessage().startsWith("error code: 1001010103, error message: code_"), ex.getMessage());
        assertEquals("error code: 1001010103, error message: FAQ 条目不存在",
                ErrorHandlerTestFixtures.renderer().wireText(ex, Locale.forLanguageTag("zh-CN")));
    }
}
