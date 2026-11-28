package com.ragagent.session.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import com.ragagent.modelruntime.stream.StreamManager;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionReadService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.conversation.SessionStopService;
import com.ragagent.session.support.SessionNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 会话面错误 i18n 纵向契约：会话 404、停止参数校验与分页详情的业务码
 * 在写出边界按请求语言渲染，对外响应码与信封形态保持不变。
 */
class SessionErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(SessionCode.class, SessionCode.values());
        ErrorResponseCodeMapper.registerAll(SessionCode.values(),
                c -> ((SessionCode) c).legacyResponseCode());
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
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

    private static SessionController controller() {
        SessionReadService read = mock(SessionReadService.class);
        when(read.get(anyString())).thenThrow(new SessionNotFoundException());
        SessionStopService stop = new SessionStopService(
                mock(MessageService.class), mock(SessionService.class), mock(StreamManager.class));
        return new SessionController(mock(SessionService.class), read,
                mock(MessageService.class), stop);
    }

    @Test
    void sessionNotFoundRendersSevenLanguages() throws Exception {
        MockMvc mockMvc = mvc(controller());
        String path = "/api/v1/sessions/missing";

        assertEquals("{\"code\":1001018003,\"message\":\"session not found\",\"data\":null}",
                body(mockMvc, 404, null, get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"会话不存在\",\"data\":null}",
                body(mockMvc, 404, "zh-CN", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"會話不存在\",\"data\":null}",
                body(mockMvc, 404, "zh-HK", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"sesión no encontrada\",\"data\":null}",
                body(mockMvc, 404, "es-ES", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"sessão não encontrada\",\"data\":null}",
                body(mockMvc, 404, "pt-BR", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"сессия не найдена\",\"data\":null}",
                body(mockMvc, 404, "ru-RU", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"ไม่พบเซสชัน\",\"data\":null}",
                body(mockMvc, 404, "th-TH", get(path)));
        assertEquals("{\"code\":1001018003,\"message\":\"session not found\",\"data\":null}",
                body(mockMvc, 404, "fr-FR", get(path)));
    }

    @Test
    void stopMissingMessageIdRendersPerLanguage() throws Exception {
        MockMvc mockMvc = mvc(controller());
        String path = "/api/v1/sessions/s-1/stop";

        assertEquals("{\"code\":1001018009,\"message\":\"message_id is required\",\"data\":null}",
                body(mockMvc, 400, null, post(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001018009,\"message\":\"message_id 不能为空\",\"data\":null}",
                body(mockMvc, 400, "zh-CN",
                        post(path).contentType("application/json").content("{}")));
        assertEquals("{\"code\":1001018009,\"message\":\"ต้องระบุ message_id\",\"data\":null}",
                body(mockMvc, 400, "th-TH",
                        post(path).contentType("application/json").content("{}")));
    }

    @Test
    void paginationDetailsRenderPerLanguage() throws Exception {
        MockMvc mockMvc = mvc(controller());

        assertEquals("{\"code\":1001001022,\"message\":\"Invalid pagination parameters\","
                        + "\"data\":\"page: must be an integer\"}",
                body(mockMvc, 400, null, get("/api/v1/sessions").param("page", "abc")));
        assertEquals("{\"code\":1001001022,\"message\":\"分页参数不合法\",\"data\":\"page: 必须是整数\"}",
                body(mockMvc, 400, "zh-CN", get("/api/v1/sessions").param("page", "abc")));
    }

    @Test
    void wireTextPrefixKeepsLegacyResponseCode() {
        BizException ex = BizException.of(SessionCode.SESSION_NOT_FOUND, 404);
        assertEquals("error code: 1001018003, error message: 会话不存在",
                ErrorHandlerTestFixtures.renderer().wireText(ex, Locale.forLanguageTag("zh-CN")));
    }
}
