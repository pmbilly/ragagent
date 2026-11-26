package com.ragagent.framework.web.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.error.ErrorCode;
import com.ragagent.framework.error.FrameworkCode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpRequestMethodNotSupportedException;

/**
 * 方法不允许 → 405（而非 catch-all 的 500）。
 *
 * <p>回归背景：GET 打到仅 {@code @PostMapping} 的路由，Spring 抛
 * {@link HttpRequestMethodNotSupportedException}，此前落 catch-all ⇒ 回 500 且打 ERROR 日志 ✗。</p>
 */
class GlobalExceptionHandlerMethodNotAllowedTest {

    @BeforeAll
    static void registerCodes() {
        // standalone 构造不经 Spring 装配：framework 码注册显式执行（与 ErrorI18nConfig 同一行）
        com.ragagent.framework.error.CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        com.ragagent.framework.error.ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
    }

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource()),
            new ErrorLocaleResolver());

    @Test
    @DisplayName("HttpRequestMethodNotSupportedException ⇒ 405 + 通用段码信封")
    void methodNotSupportedMapsTo405() {
        var resp = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("GET"), new MockHttpServletRequest());

        assertThat(resp.getStatusCode().value()).isEqualTo(405);
        // 历史形态（非 @ApiResult 路由）：{"error":{code,message,details}}
        @SuppressWarnings("unchecked")
        var body = (java.util.Map<String, Object>) resp.getBody();
        assertThat(body).isNotNull();
        @SuppressWarnings("unchecked")
        var error = (java.util.Map<String, Object>) body.get("error");
        assertThat(error.get("code")).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED.value());
        assertThat(error.get("message")).isEqualTo("Method Not Allowed");
    }
}
