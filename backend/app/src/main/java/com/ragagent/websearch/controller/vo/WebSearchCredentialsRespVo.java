package com.ragagent.websearch.controller.vo;

/** 凭据状态体：{@code {fields:{apiKey:{configured}}}}。 */
public record WebSearchCredentialsRespVo(Fields fields) {

    public record Fields(FieldStatus apiKey) {
    }

    public record FieldStatus(boolean configured) {
    }

    public static WebSearchCredentialsRespVo of(boolean configured) {
        return new WebSearchCredentialsRespVo(new Fields(new FieldStatus(configured)));
    }
}
