package com.ragagent.framework.web.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.error.FrameworkCode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;

/** 请求体 Content-Type 不受支持 → 415（而非 catch-all 的 500）。 */
class GlobalExceptionHandlerMediaTypeTest {

    @BeforeAll
    static void registerCodes() {
        com.ragagent.framework.error.CodeCache.register(FrameworkCode.class, FrameworkCode.values());
    }

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource()),
            new ErrorLocaleResolver());

    @Test
    @DisplayName("HttpMediaTypeNotSupportedException ⇒ 415 + 请求体格式错误码")
    void mediaTypeNotSupportedMapsTo415() {
        var resp = handler.handleMediaTypeNotSupported(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)),
                new MockHttpServletRequest());

        assertThat(resp.getStatusCode().value()).isEqualTo(415);
        @SuppressWarnings("unchecked")
        var body = (Map<String, Object>) resp.getBody();
        assertThat(body).isNotNull();
        @SuppressWarnings("unchecked")
        var error = (Map<String, Object>) body.get("error");
        assertThat(error.get("code")).isEqualTo(FrameworkCode.REQUEST_BODY_MALFORMED.code());
        assertThat(error.get("message")).isEqualTo("Malformed request body");
        assertThat(error.get("details")).isEqualTo("Malformed request body");
    }
}
