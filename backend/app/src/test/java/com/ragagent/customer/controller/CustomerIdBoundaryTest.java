package com.ragagent.customer.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResultAdvice;
import com.ragagent.framework.web.ApiResultInterceptor;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * customer 的 ID 边界试点：路径仍是字符串，非法 ID 在 Controller 入口转成 400；
 * 响应里的 ID 仍是字符串（前端精度与 OpenAPI 契约不变）。
 */
class CustomerIdBoundaryTest {

    private MockMvc mockMvc;
    private CustomerAdminService service;

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
    }

    @BeforeEach
    void setUp() {
        service = mock(CustomerAdminService.class);
        CustomerAdminController controller = new CustomerAdminController(service);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(ErrorHandlerTestFixtures.handler(), new ApiResultAdvice())
                .addInterceptors(new ApiResultInterceptor())
                .build();
    }

    @Test
    void numericStringIdSucceedsAndResponseIdIsString() throws Exception {
        when(service.detail(0L, 1L)).thenReturn(new CustomerAdminService.CustomerRow(
                "1", "n", "active", "***1234", 0, 0, 0, null, null, null));

        MvcResult result = mockMvc.perform(get("/api/admin/v1/customers/1")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"id\":\"1\""), body);
        verify(service).detail(0L, 1L);
    }

    @Test
    void nonNumericIdIs400WithoutTouchingService() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/admin/v1/customers/abc")).andReturn();

        assertEquals(400, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"code\":1001001031"), body);
        assertTrue(body.contains("Invalid id: id"), body);
        verify(service, never()).detail(anyLong(), anyLong());
    }
}
