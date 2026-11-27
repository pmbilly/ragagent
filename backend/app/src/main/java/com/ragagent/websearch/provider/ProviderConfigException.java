package com.ragagent.websearch.provider;

import com.ragagent.websearch.api.WebSearchCode;

/**
 * provider 参数校验失败：携带业务码与文案参数，供 HTTP 错误信封本地化；
 * {@code getMessage()} 保留英文原文，供连通性测试的 200 纯字符串输出与日志检索。
 */
public class ProviderConfigException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final WebSearchCode code;
    private final Object[] args;

    public ProviderConfigException(WebSearchCode code, String message, Object... args) {
        super(message);
        this.code = code;
        this.args = args;
    }

    public WebSearchCode code() {
        return code;
    }

    public Object[] args() {
        return args;
    }
}
