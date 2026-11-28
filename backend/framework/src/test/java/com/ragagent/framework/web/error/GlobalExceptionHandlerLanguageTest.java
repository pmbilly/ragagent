package com.ragagent.framework.web.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.web.PageParams;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;

/**
 * 通用错误面的语言渲染契约：校验 headline/details、LocalizedText details 展开、
 * 405/500 通用段、连续请求的语言隔离（线程复用不串语言）。
 */
class GlobalExceptionHandlerLanguageTest {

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

    private static MockHttpServletRequest requestWithLanguage(String tag) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        if (tag != null) {
            req.addHeader("Accept-Language", tag);
        }
        return req;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> errorOf(Object result) {
        return (Map<String, Object>) ((Map<String, Object>) ((org.springframework.http.ResponseEntity<Object>) result)
                .getBody()).get("error");
    }

    @Test
    @DisplayName("标准约束按语言渲染：headline + details 行")
    void bindValidationRendersPerLanguage() {
        BeanPropertyBindingResult binding =
                new BeanPropertyBindingResult(new PageParams(1, 20), "pageParams");
        binding.rejectValue("page_size", "Size", "size must be between 1 and 100");
        BindException bind = new BindException(new PageParams(1, 20), "pageParams");
        bind.getBindingResult().addAllErrors(binding);

        var zh = handler.handleBind(bind, requestWithLanguage("zh-CN"));
        assertEquals(400, zh.getStatusCode().value());
        Map<String, Object> zhError = errorOf(zh);
        assertEquals(FrameworkCode.PAGINATION_INVALID.code(), zhError.get("code"));
        assertEquals("分页参数不合法", zhError.get("message"));
        assertEquals("page_size: 长度必须在 1-100 之间", zhError.get("details"));

        var en = handler.handleBind(bind, requestWithLanguage(null));
        Map<String, Object> enError = errorOf(en);
        assertEquals("Invalid pagination parameters", enError.get("message"));
        assertEquals("page_size: size must be between 1 and 100", enError.get("details"));

        var hk = handler.handleBind(bind, requestWithLanguage("zh-HK"));
        assertEquals("分頁參數不合法", errorOf(hk).get("message"));
    }

    @Test
    @DisplayName("自定义注解 message 原样透出（显式清单后续批次迁移）")
    void customConstraintMessagePassesThrough() {
        record UpsertBody(String mode) {
        }
        BindException bind = new BindException(new UpsertBody("x"), "body");
        bind.rejectValue("mode", "Pattern", "mode: 必须为 append 或 replace");

        var resp = handler.handleBind(bind, requestWithLanguage(null));
        assertEquals("mode: 必须为 append 或 replace", errorOf(resp).get("details"));
    }

    @Test
    @DisplayName("LocalizedText details 在边界展开（无请求上下文构造点的延迟渲染）")
    void localizedTextDetailsRenderAtBoundary() {
        BizException biz = new BizException(
                com.ragagent.framework.error.AppError.of(FrameworkCode.VALIDATION, 400)
                        .withDetails(LocalizedText.of(FrameworkCode.REQUEST_BODY_EMPTY)));

        var zh = handler.handleBiz(biz, requestWithLanguage("zh-CN"));
        Map<String, Object> zhError = errorOf(zh);
        assertEquals("请求参数不合法", zhError.get("message"));
        assertEquals("请求体不能为空", zhError.get("details"));

        var en = handler.handleBiz(biz, requestWithLanguage(null));
        assertEquals("Request body must not be blank", errorOf(en).get("details"));
    }

    @Test
    @DisplayName("405 通用段：对外码取 FrameworkCode.METHOD_NOT_ALLOWED + 金片钉住的英文原文")
    void methodNotAllowedKeepsPinnedEnglish() {
        var resp = handler.handleMethodNotSupported(
                new org.springframework.web.HttpRequestMethodNotSupportedException("GET"),
                requestWithLanguage(null));
        assertEquals(FrameworkCode.METHOD_NOT_ALLOWED.code(), errorOf(resp).get("code"));
        assertEquals("Method Not Allowed", errorOf(resp).get("message"));

        var zh = handler.handleMethodNotSupported(
                new org.springframework.web.HttpRequestMethodNotSupportedException("GET"),
                requestWithLanguage("zh-CN"));
        assertEquals("请求方法不支持", errorOf(zh).get("message"));
    }

    @Test
    @DisplayName("连续不同语言请求互不串扰（线程复用后的语言隔离）")
    void sequentialRequestsDoNotLeakLanguage() {
        var first = handler.handleMissingParam(
                new org.springframework.web.bind.MissingServletRequestParameterException("filePath", "String"),
                requestWithLanguage("zh-CN"));
        assertEquals("缺少必填参数: filePath", errorOf(first).get("details"));

        var second = handler.handleMissingParam(
                new org.springframework.web.bind.MissingServletRequestParameterException("filePath", "String"),
                requestWithLanguage("th-TH"));
        assertEquals("ขาดพารามิเตอร์ที่จำเป็น: filePath", errorOf(second).get("details"));

        var third = handler.handleMissingParam(
                new org.springframework.web.bind.MissingServletRequestParameterException("filePath", "String"),
                requestWithLanguage(null));
        assertEquals("Missing required parameter: filePath", errorOf(third).get("details"));
    }

    @Test
    @DisplayName("无业务码的存量错误不经渲染（wire 前缀保持旧口径）")
    void legacyErrorsBypassRendering() {
        BizException legacy = BizException.notFound("Knowledge base not found");
        var resp = handler.handleBiz(legacy, requestWithLanguage("zh-CN"));
        assertEquals("Knowledge base not found", errorOf(resp).get("message"));
        assertTrue(legacy.getMessage().startsWith("error code: 1003, error message: Knowledge base not found"));
    }
}
