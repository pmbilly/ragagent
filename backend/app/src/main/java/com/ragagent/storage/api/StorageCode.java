package com.ragagent.storage.api;

import com.ragagent.framework.error.DomainCode;

/**
 * storage 域业务码（模块号 005）：存储后端 CRUD、连接测试、SSRF 与引用守卫、
 * 存储引擎能力面。
 *
 * <p>连通性失败的 details 保留清洗后的上游诊断（对外契约），只把 message 收敛为
 * 本地化模板。</p>
 */
public enum StorageCode implements DomainCode {

    // ── 校验 ──

    /** 400 tenant_id is required */
    TENANT_ID_REQUIRED(1001005001, 400, 1010),
    /** 400 name is required */
    NAME_REQUIRED(1001005002, 400, 1010),
    /** 400 storage provider "{0}" is not allowed */
    PROVIDER_NOT_ALLOWED(1001005003, 400, 1010),
    /** 400 unsupported storage provider: {0} */
    PROVIDER_UNSUPPORTED(1001005004, 400, 1010),
    /** 400 status must be active or disabled */
    STATUS_INVALID(1001005005, 400, 1010),
    /** 400 path_prefix must be a relative path without parent traversal */
    PATH_PREFIX_INVALID(1001005006, 400, 1010),
    /** 400 {0} is required */
    FIELD_REQUIRED(1001005007, 400, 1010),

    // ── 连接与存储 ──

    /** 400 storage endpoint failed SSRF validation（details 为上游原因） */
    ENDPOINT_SSRF_BLOCKED(1001005008, 400, 1000),
    /** 400 storage connection test failed（details 为清洗后的上游诊断） */
    CONNECTION_TEST_FAILED(1001005009, 400, 1000),
    /** 409 a storage backend with this name already exists */
    NAME_CONFLICT(1001005010, 409, 1005),
    /** 404 storage backend not found */
    NOT_FOUND(1001005011, 404, 1003),

    // ── 守卫 ──

    /** 400 environment storage backend is read-only */
    ENV_READONLY(1001005012, 400, 1000),
    /** 400 endpoint, region, bucket and path prefix are immutable; use storage migration instead */
    LOCATION_IMMUTABLE(1001005013, 400, 1000),
    /** 400 a default or bound storage backend cannot be disabled */
    CANNOT_DISABLE(1001005014, 400, 1000),
    /** 400 default storage backend cannot be deleted */
    CANNOT_DELETE_DEFAULT(1001005015, 400, 1000),
    /** 400 storage backend still has {0} knowledge base(s) bound to it */
    HAS_KB_BINDINGS(1001005016, 400, 1000),
    /** 400 storage backend still has {0} active resource(s) */
    HAS_ACTIVE_RESOURCES(1001005017, 400, 1000),
    /** 400 legacy storage backend cannot be deleted while old file paths may reference it */
    LEGACY_CANNOT_DELETE(1001005018, 400, 1000),
    /** 400 only an active storage backend can be the default */
    ONLY_ACTIVE_DEFAULT(1001005019, 400, 1000),

    // ── 请求体 ──

    /** 400 field 'name' is required */
    NAME_FIELD_REQUIRED(1001005020, 400, 1000),
    /** 400 field 'provider' is required */
    PROVIDER_FIELD_REQUIRED(1001005021, 400, 1000),
    /** 400 field 'name' is required\nfield 'provider' is required */
    NAME_AND_PROVIDER_REQUIRED(1001005022, 400, 1000),

    // ── 存储引擎能力面 ──

    /** 400 invalid request body */
    ENGINE_CHECK_BODY_INVALID(1001005023, 400, 1000),
    /** 403 storage engine is disabled */
    ENGINE_DISABLED(1001005024, 403, 1002),

    // ── 文件服务直写面（B13b） ──

    /** 400 missing required parameter: file_path */
    FILE_PARAM_REQUIRED(1001005025, 400, 1000),
    /** 400 invalid file path */
    FILE_PATH_INVALID(1001005026, 400, 1000),
    /** 400 missing required parameters */
    FILE_PARAMS_REQUIRED(1001005027, 400, 1000),
    /** 400 invalid tenant_id */
    INVALID_TENANT_ID(1001005028, 400, 1000),
    /** 403 invalid or expired signature */
    INVALID_SIGNATURE(1001005029, 403, 1002),
    /** 401 unauthorized: workspace context missing */
    WORKSPACE_CONTEXT_MISSING(1001005030, 401, 1001),
    /** 403 forbidden: resource not accessible */
    RESOURCE_FORBIDDEN(1001005031, 403, 1002),
    /** 403 forbidden: file path not accessible */
    FILE_PATH_FORBIDDEN(1001005032, 403, 1002),
    /** 403 forbidden: file not accessible from this resource */
    FILE_FORBIDDEN(1001005033, 403, 1002);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    StorageCode(int code, int httpStatus, int legacyResponseCode) {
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
