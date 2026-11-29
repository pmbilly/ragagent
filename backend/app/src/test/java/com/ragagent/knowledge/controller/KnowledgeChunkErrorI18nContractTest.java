package com.ragagent.knowledge.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.service.access.ChunkAccessGuard;
import com.ragagent.knowledge.service.chunk.ChunkEditService;
import com.ragagent.knowledge.service.chunk.ChunkQuestionService;
import com.ragagent.knowledge.service.chunk.ChunkReadService;
import com.ragagent.knowledge.support.ChunkNotFoundException;
import com.ragagent.knowledge.support.ChunkRevisionConflictException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 分块与预览面的错误 i18n 纵向契约：业务码在写出边界按请求语言渲染，
 * 对外响应码（含 2402 预览专用码）与 {@code @ApiResult} 信封形态保持不变。
 */
class KnowledgeChunkErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(KnowledgeCode.class, KnowledgeCode.values());
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
    }

    private static MockMvc mvc(Object... controllers) {
        GlobalExceptionHandler handler = ErrorHandlerTestFixtures.handler();
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(handler, new ApiResultAdvice())
                .addInterceptors(new ApiResultInterceptor())
                .build();
    }

    private static String body(MockMvc mockMvc, int status, String language,
                               MockHttpServletRequestBuilder req) throws Exception {
        if (language != null) {
            req.header("Accept-Language", language);
        }
        MvcResult result = mockMvc.perform(req).andReturn();
        assertEquals(status, result.getResponse().getStatus());
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static com.ragagent.knowledge.domain.Chunk chunkWithKnowledge(String id, String knowledgeId) {
        com.ragagent.knowledge.domain.Chunk chunk = new com.ragagent.knowledge.domain.Chunk();
        chunk.setId(id);
        chunk.setKnowledgeId(knowledgeId);
        return chunk;
    }

    private static ChunkController chunkController() {
        ChunkReadService read = mock(ChunkReadService.class);
        // 全局 chunk id 校验链：getChunkById 反查 knowledgeId
        when(read.getChunkById(anyLong(), eq("c-1")))
                .thenReturn(chunkWithKnowledge("c-1", "kg-1"));
        when(read.getChunkResponseByIdOnly("c-1")).thenThrow(new ChunkNotFoundException());
        ChunkEditService edit = mock(ChunkEditService.class);
        when(edit.updateDocumentChunk(anyString(), any(), any(), any()))
                .thenThrow(new ChunkRevisionConflictException());
        return new ChunkController(edit, mock(ChunkQuestionService.class), read,
                mock(ChunkAccessGuard.class));
    }

    @Test
    void chunkRevisionConflictRendersSevenLanguagesWithLegacyCode() throws Exception {
        MockMvc mockMvc = mvc(chunkController());
        String path = "/api/admin/v1/chunks/c-1";

        assertEquals("{\"code\":1001010144,\"message\":\"Chunk was modified by another user; refresh and retry\",\"data\":null}",
                body(mockMvc, 409, null, put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"分块已被其他用户修改，请刷新后重试\",\"data\":null}",
                body(mockMvc, 409, "zh-CN", put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"分塊已被其他使用者修改，請重新整理後重試\",\"data\":null}",
                body(mockMvc, 409, "zh-HK", put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"El fragmento fue modificado por otro usuario; actualiza y vuelve a intentarlo\",\"data\":null}",
                body(mockMvc, 409, "es-ES", put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"O fragmento foi modificado por outro usuário; atualize e tente novamente\",\"data\":null}",
                body(mockMvc, 409, "pt-BR", put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"Фрагмент изменён другим пользователем; обновите и повторите попытку\",\"data\":null}",
                body(mockMvc, 409, "ru-RU", put(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001010144,\"message\":\"ชิ้นส่วนถูกแก้ไขโดยผู้ใช้อื่น โปรดรีเฟรชแล้วลองใหม่\",\"data\":null}",
                body(mockMvc, 409, "th-TH", put(path).contentType("application/json").content("{}")));
        // 不支持的语言回落 en-US
        assertEquals("{\"code\":1001010144,\"message\":\"Chunk was modified by another user; refresh and retry\",\"data\":null}",
                body(mockMvc, 409, "fr-FR", put(path).contentType("application/json").content("{}")));
    }

    @Test
    void chunkNotFoundRendersPerLanguage() throws Exception {
        MockMvc mockMvc = mvc(chunkController());
        String path = "/api/admin/v1/chunks/c-1";

        assertEquals("{\"code\":1001010141,\"message\":\"Chunk not found\",\"data\":null}",
                body(mockMvc, 404, null, get(path)));
        assertEquals("{\"code\":1001010141,\"message\":\"分块不存在\",\"data\":null}",
                body(mockMvc, 404, "zh-CN", get(path)));
        assertEquals("{\"code\":1001010141,\"message\":\"ไม่พบชิ้นส่วน\",\"data\":null}",
                body(mockMvc, 404, "th-TH", get(path)));
    }

    @Test
    void chunkerPreviewOversizeKeepsDedicatedLegacyCode() throws Exception {
        MockMvc mockMvc = mvc(new ChunkerPreviewController());
        String payload = "{\"text\":\"" + "x".repeat(ChunkerPreviewController.PREVIEW_MAX_CHARS + 1) + "\"}";

        assertEquals("{\"code\":1001010198,\"message\":\"text exceeds preview limit\",\"data\":\"limit: 65536\"}",
                body(mockMvc, 413, null, post("/api/admin/v1/chunking/preview")
                        .contentType("application/json").content(payload)));
        assertEquals("{\"code\":1001010198,\"message\":\"文本超过预览上限\",\"data\":\"limit: 65536\"}",
                body(mockMvc, 413, "zh-CN", post("/api/admin/v1/chunking/preview")
                        .contentType("application/json").content(payload)));
    }

    @Test
    void wireTextPrefixKeepsLegacyResponseCode() {
        BizException ex = BizException.of(KnowledgeCode.CHUNK_REVISION_CONFLICT, 409);
        assertTrue(ex.getMessage().startsWith("error code: 1001010144, error message: code_"), ex.getMessage());
        assertEquals("error code: 1001010144, error message: 分块已被其他用户修改，请刷新后重试",
                ErrorHandlerTestFixtures.renderer().wireText(ex, Locale.forLanguageTag("zh-CN")));
    }
}
