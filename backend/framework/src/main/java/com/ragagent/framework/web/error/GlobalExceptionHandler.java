package com.ragagent.framework.web.error;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResultMarkers;
import com.ragagent.framework.web.PageParams;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一错误形态：{@code {"code": N, "message": "...", "data": details}}。
 * 未标注 {@code @ApiResult} 的存量控制器由 {@code ApiResultMarkers} 分派为
 * {@code {"error": {code, message, details}}}——清单只许减（见 check-api-envelope）。
 *
 * <p>带业务码的错误在写出边界按请求语言渲染（{@code code_<业务码>} → MessageSource）；
 * 纯文案错误（存量 BizException 与本处理器旧构造）原样透出。响应 {@code code} 字段
 * 存业务码，响应只有原 code 字段。</p>
 *
 * <p>分派依据是 {@link ApiResultMarkers#isActive} 读的请求属性（由 {@code ApiResultInterceptor}
 * 在门禁之前打标）。有一种形态**无论哪种控制器都保持原样**：未映射路径的 404
 * {@code text/plain "404 page not found"} —— 它没有 Handler，打不上标，且属协议文本不翻译。</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ErrorMessageRenderer renderer;
    private final ErrorLocaleResolver localeResolver;

    public GlobalExceptionHandler(ErrorMessageRenderer renderer, ErrorLocaleResolver localeResolver) {
        this.renderer = renderer;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Object> handleBiz(BizException ex, HttpServletRequest req) {
        return respond(ex.appError(), req);
    }

    /**
     * Spring 6.1 对未映射路径抛 NoResourceFoundException（落到 handleOther 会变 500）。
     * 对照 gin 默认 404："404 page not found"（text/plain）。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<String> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(404)
                .contentType(MediaType.TEXT_PLAIN)
                .body("404 page not found");
    }


    /**
     * 缺少必填查询参数 → 400（此前落到「未捕获异常」分支，返回 500）。
     *
     * <p>例：{@code /files/signed-url} 只认 camel 的 {@code filePath}，
     * 传 {@code file_path} 时应当明确告诉调用方参数缺失，而不是 500。</p>
     */
    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    public ResponseEntity<Object> handleMissingParam(
            org.springframework.web.bind.MissingServletRequestParameterException ex,
            HttpServletRequest req) {
        AppError e = AppError.of(FrameworkCode.VALIDATION, 400)
                .withDetails(LocalizedText.of(FrameworkCode.MISSING_REQUEST_PARAM, ex.getParameterName()));
        return respond(e, req);
    }

    // ── 参数校验异常 → 400 信封（details 为字段级文案，多条 "\n" 连接）──

    /** 请求体约束校验失败（@Valid DTO）与 @ModelAttribute 绑定失败。 */
    @ExceptionHandler(org.springframework.validation.BindException.class)
    public ResponseEntity<Object> handleBind(org.springframework.validation.BindException ex,
            HttpServletRequest req) {
        Locale locale = localeResolver.resolve(req);
        boolean pagination = ex.getTarget() instanceof PageParams
                || ex.getBindingResult().getFieldErrors().stream()
                        .allMatch(fe -> "page".equals(fe.getField()) || "pageSize".equals(fe.getField())
                                || "page_size".equals(fe.getField()));
        List<String> lines = new ArrayList<>();
        for (org.springframework.validation.FieldError fe : ex.getBindingResult().getFieldErrors()) {
            String msg = constraintText(fe, locale);
            // 校验注解已给出 "field: 说明" 完整文案时直接使用（字段名取线格式键名）
            lines.add(msg.matches("^[a-z][A-Za-z0-9_]*: .*") ? msg : fe.getField() + ": " + msg);
        }
        if (lines.isEmpty()) {
            lines.add(renderer.render(FrameworkCode.VALIDATION.code(), locale));
        }
        java.util.Collections.sort(lines); // 校验器不保证字段顺序，多行 details 取字典序（确定性）
        AppError e = AppError.of(pagination ? FrameworkCode.PAGINATION_INVALID : FrameworkCode.VALIDATION, 400)
                .withDetails(String.join("\n", lines));
        return respond(e, req);
    }

    /** 方法级参数校验失败（Spring 6.1 内建方法校验，如 @ModelAttribute record 上的约束）。 */
    @ExceptionHandler(org.springframework.web.method.annotation.HandlerMethodValidationException.class)
    public ResponseEntity<Object> handleMethodValidation(
            org.springframework.web.method.annotation.HandlerMethodValidationException ex,
            HttpServletRequest req) {
        Locale locale = localeResolver.resolve(req);
        List<String> lines = new ArrayList<>();
        ex.getParameterValidationResults().forEach(r ->
                r.getResolvableErrors().forEach(err -> {
                    String msg = constraintMessage(err.getDefaultMessage(), locale);
                    lines.add(msg.matches("^[a-z][A-Za-z0-9_]*: .*") ? msg : extractField(err) + ": " + msg);
                }));
        java.util.Collections.sort(lines); // 与 handleBind 同款：多行 details 取字典序（确定性）
        if (lines.isEmpty()) {
            lines.add(renderer.render(FrameworkCode.VALIDATION.code(), locale));
        }
        AppError e = AppError.of(FrameworkCode.VALIDATION, 400)
                .withDetails(String.join("\n", lines));
        return respond(e, req);
    }

    /** 单个 query 变量类型不匹配（如 page=abc）。 */
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Object> handleTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex,
            HttpServletRequest req) {
        Locale locale = localeResolver.resolve(req);
        String name = ex.getName();
        boolean pagination = "page".equals(name) || "page_size".equals(name);
        AppError e = AppError.of(pagination ? FrameworkCode.PAGINATION_INVALID : FrameworkCode.VALIDATION, 400)
                .withDetails(name + ": " + renderer.render(FrameworkCode.FIELD_TYPE_MISMATCH.code(), locale));
        return respond(e, req);
    }

    /** 请求体不可读：空体 / 畸形 JSON / 字段类型错。 */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Object> handleNotReadable(
            org.springframework.http.converter.HttpMessageNotReadableException ex,
            HttpServletRequest req) {
        Locale locale = localeResolver.resolve(req);
        String details = renderer.render(FrameworkCode.REQUEST_BODY_MALFORMED.code(), locale);
        Throwable cause = ex.getCause();
        if (ex.getMessage() != null && ex.getMessage().contains("Required request body")) {
            details = renderer.render(FrameworkCode.REQUEST_BODY_EMPTY.code(), locale);
        } else if (cause instanceof com.fasterxml.jackson.databind.exc.MismatchedInputException mie
                && !mie.getPath().isEmpty()) {
            String field = fieldPath(mie);
            if (!field.isEmpty()) {
                details = field + ": " + renderer.render(FrameworkCode.FIELD_TYPE_MISMATCH.code(), locale);
            }
        }
        AppError e = AppError.of(FrameworkCode.VALIDATION, 400).withDetails(details);
        return respond(e, req);
    }

    /** Jackson 路径 → {@code items[0].name} 形态（数组下标跟随前一段字段）。 */
    private static String fieldPath(com.fasterxml.jackson.databind.exc.MismatchedInputException ex) {
        StringBuilder path = new StringBuilder();
        for (com.fasterxml.jackson.databind.JsonMappingException.Reference ref : ex.getPath()) {
            if (ref.getFieldName() != null) {
                if (path.length() > 0) {
                    path.append('.');
                }
                path.append(ref.getFieldName());
            } else if (ref.getIndex() >= 0) {
                path.append('[').append(ref.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    /**
     * 请求体 Content-Type 不受支持（typed {@code @RequestBody} 需要 JSON）。
     *
     * <p>此前落到 catch-all 返回 500；这是客户端错误，语义为 415。</p>
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Object> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex,
            HttpServletRequest req) {
        Locale locale = localeResolver.resolve(req);
        AppError e = AppError.of(FrameworkCode.REQUEST_BODY_MALFORMED, 415)
                .withDetails(renderer.render(FrameworkCode.REQUEST_BODY_MALFORMED.code(), locale));
        return respond(e, req);
    }

    /**
     * 约束文案按请求语言渲染：标准约束（空值/区间/上下限/正则/类型）走业务码；
     * 自定义 message（注解 message 属性）原样透出——显式清单见
     * {@code docs/internal/plans/error-i18n-baseline/README.md}。
     */
    private String constraintText(org.springframework.validation.FieldError fe, Locale locale) {
        return constraintMessage(fe.getDefaultMessage(), locale);
    }

    private String constraintMessage(String msg, Locale locale) {
        if (msg == null) {
            return renderer.render(FrameworkCode.FIELD_INVALID.code(), locale);
        }
        if (msg.contains("type mismatch") || msg.contains("Failed to convert")
                || msg.startsWith("Failed to convert")) {
            return renderer.render(FrameworkCode.FIELD_TYPE_MISMATCH.code(), locale);
        }
        if (msg.contains("characters") && !msg.startsWith("size must be")) {
            return msg; // 自定义消息（如长度说明）原样保留
        }
        if (msg.equals("must not be blank") || msg.equals("must not be null") || msg.equals("must not be empty")) {
            return renderer.render(FrameworkCode.FIELD_REQUIRED.code(), locale);
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("must be greater than or equal to (\\d+)").matcher(msg);
        if (m.find()) {
            return renderer.render(FrameworkCode.FIELD_MIN_VALUE.code(), locale, m.group(1));
        }
        m = java.util.regex.Pattern.compile("must be less than or equal to (\\d+)").matcher(msg);
        if (m.find()) {
            return renderer.render(FrameworkCode.FIELD_MAX_VALUE.code(), locale, m.group(1));
        }
        m = java.util.regex.Pattern.compile("size must be between (\\d+) and (\\d+)").matcher(msg);
        if (m.find()) {
            return renderer.render(FrameworkCode.FIELD_SIZE_RANGE.code(), locale, m.group(1), m.group(2));
        }
        if (msg.startsWith("must match")) {
            return renderer.render(FrameworkCode.FIELD_PATTERN_MISMATCH.code(), locale);
        }
        return msg;
    }

    private String extractField(org.springframework.context.MessageSourceResolvable err) {
        Object[] args = err.getArguments();
        if (args != null) {
            for (Object a : args) {
                if (a instanceof jakarta.validation.ConstraintViolation<?> cv
                        && cv.getPropertyPath() != null) {
                    String s = cv.getPropertyPath().toString();
                    int idx = s.lastIndexOf('.');
                    return idx < 0 ? s : s.substring(idx + 1);
                }
            }
        }
        String[] codes = err.getCodes();
        return codes != null && codes.length > 0 ? codes[codes.length - 1] : "参数";
    }

    /**
     * 方法不允许（如 GET 打到仅 POST 的路由）。
     *
     * <p>不落 {@link #handleOther} 的 catch-all——那会回 <b>500</b> 并打 ERROR 日志，而语义上
     * 这是客户端错误 ⇒ 405 + 通用段码 {@code METHOD_NOT_ALLOWED}，
     * 信封分派同样走 {@link #respond}。</p>
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Object> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        return respond(AppError.of(FrameworkCode.METHOD_NOT_ALLOWED, 405), req);
    }

    /**
     * 客户端在文件/视频流传输中提前断开（Broken pipe）。
     *
     * <p>响应已提交，不能再写 JSON 错误信封；这不是服务端异常，按 DEBUG 记录即可，
     * 避免每次取消下载都打 ERROR 并触发二次 {@code HttpMessageNotWritableException}。</p>
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleClientAbort(AsyncRequestNotUsableException ex) {
        log.debug("client aborted response", ex);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleOther(Exception ex, HttpServletRequest req) {
        log.error("unhandled exception", ex);
        return respond(AppError.of(FrameworkCode.INTERNAL_SERVER, 500), req);
    }

    /**
     * 渲染 + 错误体形态分派：带业务码的错误按请求语言渲染 message（details 中的
     * {@link LocalizedText} 一并渲染）；{@code @ApiResult} 路由 → 统一外壳
     * {@code {code, message, data}}（data 承载 details）；其余路由 → 存量信封形态。
     */
    private ResponseEntity<Object> respond(AppError e, HttpServletRequest req) {
        AppError out = e;
        if (out.hasBusinessCode()) {
            Locale locale = localeResolver.resolve(req);
            out = out.withRenderedMessage(renderer.render(out, locale));
            Object details = out.details();
            if (details instanceof LocalizedText lt) {
                out = out.withDetails(renderer.render(lt.code().code(), locale, lt.args().toArray()));
            }
        }
        Object body = ApiResultMarkers.isActive(req)
                ? ApiResponse.fail(out.code(), out.message(), out.details())
                : errorBody(out);
        return ResponseEntity.status(out.httpCode()).body(body);
    }


    /**
     * 错误体 = {@code {"error":{"code","message","details"}}}（键序按契约标准声明序；
     * details 可为 null——可空字段显式输出）。
     */
    private ErrorEnvelope errorBody(AppError e) {
        return ErrorEnvelope.of(e.code(), e.message(), e.details());
    }
}
