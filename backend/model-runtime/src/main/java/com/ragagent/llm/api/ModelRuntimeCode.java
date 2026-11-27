package com.ragagent.llm.api;

import com.ragagent.framework.error.DomainCode;

/**
 * model-runtime 业务码（模块号 020）：厂商配置校验、Remote API 出站与响应读取诊断。
 *
 * <p>厂商校验按场景复用一码、厂商展示名作为参数（如「API 密钥缺失」「模型名缺失」
 * 「base URL 缺失」各一码），不为每个厂商复制同义码。上游 HTTP 状态、provider code
 * 与响应体只进日志，不进入用户文案；协议字段不翻译。</p>
 */
public enum ModelRuntimeCode implements DomainCode {

    // ── 厂商配置校验 ──
    /** 400 API key is required for {0} */
    API_KEY_REQUIRED(1001020001, 400, 1000),
    /** 400 model name is required */
    MODEL_NAME_REQUIRED(1001020002, 400, 1000),
    /** 400 base URL is required for {0} */
    BASE_URL_REQUIRED(1001020003, 400, 1000),
    /** 400 deployment name (model name) is required */
    DEPLOYMENT_NAME_REQUIRED(1001020004, 400, 1000),
    /** 400 Azure resource endpoint (base URL) is required */
    AZURE_ENDPOINT_REQUIRED(1001020005, 400, 1000),
    /** 400 model is nil */
    MODEL_NIL(1001020006, 400, 1000),
    /** 400 chat config is required */
    CHAT_CONFIG_REQUIRED(1001020007, 400, 1000),
    /** 400 unsupported chat model source: {0} */
    CHAT_SOURCE_UNSUPPORTED(1001020008, 400, 1000),

    // ── 出站校验与传输 ──
    /** 400 baseURL SSRF check failed */
    BASE_URL_SSRF_FAILED(1001020009, 400, 1000),
    /** 500 endpoint SSRF check failed */
    ENDPOINT_SSRF_FAILED(1001020010, 500, 1007),
    /** 500 failed to serialize model request */
    REQUEST_MARSHAL_FAILED(1001020011, 500, 1007),
    /** 500 failed to create model request */
    REQUEST_CREATE_FAILED(1001020012, 500, 1007),
    /** 500 failed to send model request */
    REQUEST_SEND_FAILED(1001020013, 500, 1007),
    /** 500 model request interrupted */
    REQUEST_INTERRUPTED(1001020014, 500, 1007),
    /** 500 failed to read model response */
    RESPONSE_READ_FAILED(1001020015, 500, 1007),
    /** 500 failed to decode model response */
    RESPONSE_DECODE_FAILED(1001020016, 500, 1007),
    /** 500 model provider returned an empty response */
    RESPONSE_EMPTY(1001020017, 500, 1007),
    /** 500 model provider request failed */
    PROVIDER_REQUEST_FAILED(1001020018, 500, 1007);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    ModelRuntimeCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
