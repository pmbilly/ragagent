package com.ragagent.websearch.api;

import com.ragagent.framework.error.DomainCode;

/**
 * websearch 域业务码（模块号 008）：provider 配置校验、凭据管理与连通性测试。
 *
 * <p>provider 参数校验文案由适配层生成（每 provider 专属），错误信封按业务码渲染；
 * 连通性测试的 200 结果载荷保持英文直出（非错误信封出口）。</p>
 */
public enum WebSearchCode implements DomainCode {

    // ── provider 配置校验 ──

    /** 500 tenant ID is required */
    TENANT_ID_REQUIRED(1001008001, 500, 1007),
    /** 500 invalid provider type: {0} */
    INVALID_PROVIDER_TYPE(1001008002, 500, 1007),
    /** 500 API key is required for {0} provider */
    API_KEY_REQUIRED(1001008003, 500, 1007),
    /** 500 engine ID is required for Google provider */
    ENGINE_ID_REQUIRED(1001008004, 500, 1007),
    /** 500 invalid Zhipu search engine: {0} */
    ZHIPU_ENGINE_INVALID(1001008005, 500, 1007),
    /** 500 invalid Zhipu content size: {0} */
    ZHIPU_SIZE_INVALID(1001008006, 500, 1007),
    /** 500 invalid Metaso search scope: {0} */
    METASO_SCOPE_INVALID(1001008007, 500, 1007),
    /** 500 invalid Bocha freshness: {0} */
    BOCHA_FRESHNESS_INVALID(1001008008, 500, 1007),
    /** 500 base_url is required for SearXNG provider */
    SEARXNG_BASE_URL_REQUIRED(1001008009, 500, 1007),
    /** 500 invalid SearXNG base_url: {0} */
    SEARXNG_URL_INVALID(1001008010, 500, 1007),
    /** 500 invalid SearXNG base_url scheme: {0} */
    SEARXNG_SCHEME_INVALID(1001008011, 500, 1007),
    /** 500 SSRF validation failed: {0}（代理地址出站校验） */
    PROXY_URL_BLOCKED(1001008025, 500, 1007),

    // ── provider 管理面 ──

    /** 500 web search provider not found（服务层内部面） */
    SERVICE_PROVIDER_NOT_FOUND(1001008012, 500, 1007),
    /** 500 unknown credential field: {0}（服务层内部面） */
    SERVICE_UNKNOWN_CREDENTIAL_FIELD(1001008013, 500, 1007),
    /** 500 failed to create web search provider */
    CREATE_FAILED(1001008014, 500, 1007),
    /** 500 failed to update web search provider */
    UPDATE_FAILED(1001008015, 500, 1007),
    /** 500 failed to delete web search provider */
    DELETE_FAILED(1001008016, 500, 1007),

    // ── 凭据面 ──

    /** 400 Workspace ID cannot be empty */
    WORKSPACE_ID_REQUIRED(1001008017, 400, 1000),
    /** 404 web search provider not found */
    NOT_FOUND(1001008018, 404, 1003),
    /** 400 unknown credential field: {0}（请求面） */
    UNKNOWN_CREDENTIAL_FIELD(1001008019, 400, 1000),
    /** 500 failed to update credentials: {0} */
    CREDENTIALS_UPDATE_FAILED(1001008020, 500, 1007),
    /** 500 failed to clear credential: {0} */
    CREDENTIALS_CLEAR_FAILED(1001008021, 500, 1007),

    // ── 请求体 ──

    /** 400 field 'name' is required */
    NAME_FIELD_REQUIRED(1001008022, 400, 1000),
    /** 400 field 'provider' is required */
    PROVIDER_FIELD_REQUIRED(1001008023, 400, 1000),
    /** 400 field 'name' is required\nfield 'provider' is required */
    NAME_AND_PROVIDER_REQUIRED(1001008024, 400, 1000),
    /** 401 unauthorized: workspace context missing */
    TENANT_MISSING(1001008026, 401, 1001);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    WebSearchCode(int code, int httpStatus, int legacyResponseCode) {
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
