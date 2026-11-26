package com.ragagent.framework.error;

import java.util.Arrays;
import java.util.List;

/**
 * 待渲染的 details 文本：无请求上下文的构造点（如 RequestBodyAdvice）用业务码 + 参数
 * 表达 details，由错误写出边界按请求语言渲染后落 JSON——包装类型不得漏到响应体。
 */
public record LocalizedText(DomainCode code, List<Object> args) {

    public LocalizedText {
        args = args == null ? List.of() : List.copyOf(args);
    }

    public static LocalizedText of(DomainCode code, Object... args) {
        return new LocalizedText(code, Arrays.asList(args));
    }
}
