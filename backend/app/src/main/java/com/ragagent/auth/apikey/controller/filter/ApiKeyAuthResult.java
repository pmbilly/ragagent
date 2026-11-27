package com.ragagent.auth.apikey.controller.filter;

import com.ragagent.auth.api.AuthCode;

/** 认证结果：{@code Passed} 已写上下文（继续过滤链）；{@code Rejected} 由边界写出响应。 */
public sealed interface ApiKeyAuthResult {

    /** 通过；principal / scope 上下文已写入。 */
    record Passed() implements ApiKeyAuthResult {
    }

    /**
     * 拒绝：{@code status} + 业务码 + 文案参数；边界按请求 Locale 渲染后写出。
     * {@code taggedCode} 为真时额外输出 {@code "code":"TENANT_REQUIRED"}（工作区必填契约）。
     */
    record Rejected(int status, AuthCode code, Object[] args,
                    boolean taggedCode) implements ApiKeyAuthResult {

        public static Rejected of(int status, AuthCode code, Object... args) {
            return new Rejected(status, code, args, false);
        }

        public static Rejected tagged(int status, AuthCode code) {
            return new Rejected(status, code, new Object[0], true);
        }
    }
}
