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
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * customer 试点纵向契约（错误 i18n 的首个业务域）：
 *
 * <p>验证四件事——① 业务码错误在边界按请求语言渲染（无头 = en-US、zh-CN = 中文、
 * 其余五语种各取一次）；② 404 的对外响应码 / HTTP 状态 / 信封形态**逐字节不变**
 * （404+1001030002，{@code @ApiResult} 外壳 {@code {code,message,data}}）；请求体语法错误
 * 自 typed {@code @RequestBody} 起统一走框架校验码 1001001011（B 类变更，见方案台账）；
 * ③ wire 前缀仍为对外响应码（{@code error code: 1001030002, ...}）；④ 渲染走真实
 * properties 资源（framework 通用 + app 业务域两组 basename）。</p>
 */
class CustomerAdminErrorContractTest {

    private MockMvc mockMvc;

    @BeforeAll
    static void registerCodes() {
        // standalone MockMvc 不经 Spring 上下文：业务码注册显式执行（与组合根 ErrorCodeWiring 同一行）
        CodeCache.register(CustomerCode.class, CustomerCode.values());
        // typed body 的语法错误走框架校验码，渲染前也必须注册
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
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
        // 无头 → en-US；typed body 起走框架校验码 1001001011，信封键序 code→message→data
        assertEquals("{\"code\":1001001011,\"message\":\"Invalid request parameters\",\"data\":\"Malformed request body\"}",
                bodyOf(400, null, updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"请求参数不合法\",\"data\":\"请求体格式不正确\"}",
                bodyOf(400, "zh-CN", updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"請求參數不合法\",\"data\":\"請求體格式不正確\"}",
                bodyOf(400, "zh-HK", updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"Parámetros de la solicitud no válidos\","
                        + "\"data\":\"Cuerpo de la solicitud con formato incorrecto\"}",
                bodyOf(400, "es-ES", updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"Parâmetros da solicitação inválidos\","
                        + "\"data\":\"Corpo da solicitação malformado\"}",
                bodyOf(400, "pt-BR", updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"Некорректные параметры запроса\","
                        + "\"data\":\"Некорректный формат тела запроса\"}",
                bodyOf(400, "ru-RU", updateWithBody(raw)));
        assertEquals("{\"code\":1001001011,\"message\":\"พารามิเตอร์คำขอไม่ถูกต้อง\","
                        + "\"data\":\"รูปแบบเนื้อหาคำขอไม่ถูกต้อง\"}",
                bodyOf(400, "th-TH", updateWithBody(raw)));
        // 不支持语言回落 en-US
        assertEquals("{\"code\":1001001011,\"message\":\"Invalid request parameters\",\"data\":\"Malformed request body\"}",
                bodyOf(400, "fr-FR", updateWithBody(raw)));
    }

    private static MockHttpServletRequestBuilder updateWithBody(String raw) {
        return put("/api/admin/v1/customers/c1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(raw);
    }

    @Test
    void typedBodyWithoutJsonContentTypeIs415() throws Exception {
        MvcResult result = mockMvc.perform(put("/api/admin/v1/customers/c1").content("{not-json}")).andReturn();
        assertEquals(415, result.getResponse().getStatus());
    }

    @Test
    void notFoundRendersPerRequestLanguageWithUnchangedEnvelope() throws Exception {
        assertEquals("{\"code\":1001030002,\"message\":\"customer not found\",\"data\":null}",
                bodyOf(404, null, get("/api/admin/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"客户不存在\",\"data\":null}",
                bodyOf(404, "zh-CN", get("/api/admin/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"Cliente no encontrado\",\"data\":null}",
                bodyOf(404, "es", get("/api/admin/v1/customers/missing-1")));
        // 连续不同语言请求互不串扰（线程复用后的语言隔离）
        assertEquals("{\"code\":1001030002,\"message\":\"Клиент не найден\",\"data\":null}",
                bodyOf(404, "ru", get("/api/admin/v1/customers/missing-1")));
        assertEquals("{\"code\":1001030002,\"message\":\"customer not found\",\"data\":null}",
                bodyOf(404, null, get("/api/admin/v1/customers/missing-1")));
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
