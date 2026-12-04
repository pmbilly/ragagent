package com.ragagent.framework.web.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

/**
 * 客户端断连不落 catch-all：不返回 500 JSON 错误信封，也不产生二次转换异常。
 */
class GlobalExceptionHandlerClientAbortTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource()),
            new ErrorLocaleResolver());

    @Test
    @DisplayName("AsyncRequestNotUsableException ⇒ 200 空响应，而非 500 错误信封")
    void clientAbortDoesNotBecome500Envelope() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .build();

        var response = mvc.perform(get("/probe")).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEmpty();
    }

    @RestController
    static class ProbeController {

        @GetMapping("/probe")
        String probe() throws AsyncRequestNotUsableException {
            throw new AsyncRequestNotUsableException(
                    "ServletOutputStream failed to write: java.io.IOException: Broken pipe");
        }
    }
}
