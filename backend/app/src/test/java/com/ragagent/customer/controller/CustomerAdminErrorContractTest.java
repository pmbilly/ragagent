package com.ragagent.customer.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * customer 试点纵向契约（错误 i18n 的首个业务域）：
 *
 * <p>验证四件事——① 业务码错误在边界按请求语言渲染（无头 = en-US、zh-CN = 中文、
 * 其余五语种各取一次）；② 迁移后对外响应码 / HTTP 状态 / 信封形态**逐字节不变**
 * （400+1001030001、404+1001030002，{@code @ApiResult} 外壳 {@code {code,message,data}}）；
 * ③ wire 前缀仍为对外响应码（{@code error code: 1001030002, ...}）；④ 渲染走真实
 * properties 资源（framework 通用 + app 业务域两组 basename）。</p>
 */
class CustomerAdminErrorContractTest {

    private MockMvc mockMvc;

    @BeforeAll
    static void registerCodes() {
        // standalone MockMvc 不经 Spring 上下文：业务码注册显式执行（与组合根 ErrorCodeWiring 同一行）
        com.ragagent.framework.error.CodeCache.register(CustomerCode.class, CustomerCode.values());
        ErrorResponseCodeMapper.registerAll(CustomerCode.values(), c -> ((CustomerCode) c).legacyResponseCode());
    }

    @BeforeEach
    void setUp() {
        GlobalExceptionHandler handler = ErrorHandlerTestFixtures.handler();

        CustomerAdminService service = mock(CustomerAdminService.class);
        when(service.detail(anyLong(), anyString()))
                .thenThrow(new CustomerAdminService.CustomerNotFoundException("missing-1"));
        CustomerAdminController controller = new CustomerAdminController(service);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(handler, new ApiResultAdvice())
                .addInterceptors(new ApiResultInterceptor())
                .build();
    }

    private String bodyOf(int status, String acceptLanguage, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder)
            throws Exception {
        if (acceptLanguage != null) {
            builder.header("Accept-Language", acceptLanguage);
        }
        MvcResult result = mockMvc.perform(builder).andReturn();
        assertEquals(status, result.getResponse().getStatus());
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void malformedBodyRendersPerRequestLanguageWithUnchangedEnvelope() throws Exception {
        String raw = "{not-json";
        // 无头 → en-US；对外码 1001030001 与信封键序 code→message→data 逐字节不变
        assertEquals("{\"code\":1001030001,\"message\":\"invalid request body\",\"data\":null}",
                bodyOf(400, null, put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"请求体不合法\",\"data\":null}",
                bodyOf(400, "zh-CN", put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"請求體不合法\",\"data\":null}",
                bodyOf(400, "zh-HK", put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"Cuerpo de la solicitud no válido\",\"data\":null}",
                bodyOf(400, "es-ES", put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"Corpo da solicitação inválido\",\"data\":null}",
                bodyOf(400, "pt-BR", put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"Некорректное тело запроса\",\"data\":null}",
                bodyOf(400, "ru-RU", put("/api/v1/customers/c1").content(raw)));
        assertEquals("{\"code\":1001030001,\"message\":\"เนื้อหาคำขอไม่ถูกต้อง\",\"data\":null}",
                bodyOf(400, "th-TH", put("/api/v1/customers/c1").content(raw)));
        // 不支持语言回落 en-US
        assertEquals("{\"code\":1001030001,\"message\":\"invalid request body\",\"data\":null}",
                bodyOf(400, "fr-FR", put("/api/v1/customers/c1").content(raw)));
    }

    @Test
    void notFoundRendersPerRequestLanguageWithUnchangedEnvelope() throws Exception {
        assertEquals("{\"code\":1001030002,\"message\":\"customer not found\",\"data\":null}",
                bodyOf(404, null, get("/api/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"客户不存在\",\"data\":null}",
                bodyOf(404, "zh-CN", get("/api/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"Cliente no encontrado\",\"data\":null}",
                bodyOf(404, "es", get("/api/v1/customers/missing-1")));
        // 连续不同语言请求互不串扰（线程复用后的语言隔离）
        assertEquals("{\"code\":1001030002,\"message\":\"Клиент не найден\",\"data\":null}",
                bodyOf(404, "ru", get("/api/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"customer not found\",\"data\":null}",
                bodyOf(404, null, get("/api/v1/customers/missing-1")));
    }

    @Test
    void wirePrefixKeepsLegacyResponseCode() {
        // wire 前缀契约：对外码在前，文案占位为派生 key（边界渲染前）
        String prefix = com.ragagent.framework.error.BizException
                .of(com.ragagent.customer.api.CustomerCode.CUSTOMER_NOT_FOUND, 404).getMessage();
        assertTrue(prefix.startsWith("error code: 1001030002, error message: "), () -> prefix);
        // 渲染后只本地化 message 部分，前缀不动
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        assertEquals("error code: 1001030002, error message: 客户不存在",
                renderer.wireText(com.ragagent.framework.error.BizException
                        .of(com.ragagent.customer.api.CustomerCode.CUSTOMER_NOT_FOUND, 404),
                        Locale.forLanguageTag("zh-CN")));
    }
}
