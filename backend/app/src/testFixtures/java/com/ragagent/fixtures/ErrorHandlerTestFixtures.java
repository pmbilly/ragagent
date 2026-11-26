package com.ragagent.fixtures;

import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.web.error.ErrorI18nConfig;
import com.ragagent.framework.web.error.ErrorLocaleResolver;
import com.ragagent.framework.web.error.GlobalExceptionHandler;
import com.ragagent.framework.web.error.MessageSourceErrorRenderer;

/**
 * 错误处理测试夹具：standalone MockMvc 用的 {@link GlobalExceptionHandler}
 * 组装（真实渲染器 + 真实资源 + 真实 Locale 解析），与运行时 {@code ErrorI18nConfig}
 * 同一资源构造点，避免测试与生产口径漂移。
 */
public final class ErrorHandlerTestFixtures {

    private ErrorHandlerTestFixtures() {
    }

    /** 全链组件就绪的异常处理器（渲染按请求语言，响应码走集中映射）。 */
    public static GlobalExceptionHandler handler() {
        return new GlobalExceptionHandler(renderer(), new ErrorLocaleResolver());
    }

    /** 双 basename 资源渲染器（测试内也可单独用于 wireText / render 断言）。 */
    public static ErrorMessageRenderer renderer() {
        return new MessageSourceErrorRenderer(ErrorI18nConfig.defaultErrorMessageSource());
    }
}
