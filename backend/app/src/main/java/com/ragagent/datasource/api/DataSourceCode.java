package com.ragagent.datasource.api;

import com.ragagent.framework.error.DomainCode;

/**
 * datasource 域业务码（模块号 012）：数据源 CRUD、连接与凭据校验、
 * 同步控制与日志、知识库归属守卫、连接器诊断映射。
 *
 * <p>连接器层（{@code ConnectorException}）的固定诊断在这里按类型映射为码，
 * 不再把上游 {@code getMessage()} 直接当作 CLI 文案：未知异常收敛为稳定文案，
 * 原始诊断只记日志。</p>
 */
public enum DataSourceCode implements DomainCode {

    // ── 上下文与归属 ──

    /** 401 unauthorized */
    UNAUTHORIZED(1001012001, 401, 1001),
    /** 401 unauthorized: workspace context missing */
    WORKSPACE_CONTEXT_MISSING(1001012002, 401, 1001),
    /** 403 access denied */
    ACCESS_DENIED(1001012003, 403, 1002),
    /** 404 data source not found */
    DATA_SOURCE_NOT_FOUND(1001012004, 404, 1003),
    /** 404 knowledge base not found */
    KB_NOT_FOUND(1001012005, 404, 1003),
    /** 404 sync log not found */
    SYNC_LOG_NOT_FOUND(1001012006, 404, 1003),

    // ── 请求体与参数 ──

    /** 400 invalid request */
    INVALID_REQUEST(1001012007, 400, 1000),
    /** 400 invalid request: type and credentials are required */
    VALIDATE_CREDENTIALS_REQUIRED(1001012008, 400, 1000),
    /** 400 limit must be between 1 and {0} */
    LIST_LIMIT_RANGE(1001012009, 400, 1000),
    /** 400 kb_id is required */
    KB_ID_REQUIRED(1001012010, 400, 1000),
    /** 400 Workspace ID cannot be empty */
    WORKSPACE_ID_REQUIRED(1001012011, 400, 1000),
    /** 400 field 'credentials' is required */
    CREDENTIALS_FIELD_REQUIRED(1001012012, 400, 1000),
    /** 400 credentials map must be non-empty; to remove credentials use DELETE /credentials/credentials */
    CREDENTIALS_MAP_EMPTY(1001012013, 400, 1000),
    /** 400 unknown credential field: {0} */
    UNKNOWN_CREDENTIAL_FIELD(1001012014, 400, 1000),
    /** 400 knowledge base ID and tag name are required */
    TAG_TARGET_REQUIRED(1001012015, 400, 1000),

    // ── 服务失败 ──

    /** 500 failed to list data sources */
    LIST_FAILED(1001012016, 500, 1007),
    /** 500 failed to delete data source */
    DELETE_FAILED(1001012017, 500, 1007),
    /** 500 data source lookup failed */
    LOOKUP_FAILED(1001012018, 500, 1007),
    /** 400 failed to update credentials: {0} */
    CREDENTIALS_UPDATE_FAILED(1001012019, 400, 1000),
    /** 500 failed to clear credentials: {0} */
    CREDENTIALS_CLEAR_FAILED(1001012020, 500, 1007),
    /** 400 data source configuration is invalid */
    CONFIGURATION_INVALID(1001012021, 400, 1000),
    /** 400 changing knowledge base is not allowed */
    KB_CHANGE_FORBIDDEN(1001012022, 400, 1000),
    /** 400 data source is not active */
    NOT_ACTIVE(1001012023, 400, 1000),
    /** 400 data source operation failed */
    OPERATION_FAILED(1001012024, 400, 1000),
    /** 400 failed to read sync logs */
    SYNC_LOG_READ_FAILED(1001012025, 400, 1000),

    // ── 连接器诊断 ──

    /** 400 connector type not found in registry */
    CONNECTOR_TYPE_NOT_FOUND(1001012026, 400, 1000),
    /** 400 invalid configuration: {0} */
    CONNECTOR_CONFIG_INVALID(1001012027, 400, 1000),
    /** 400 invalid configuration */
    CONNECTOR_CONFIG_INVALID_BARE(1001012028, 400, 1000),
    /** 400 invalid credentials: {0} */
    CONNECTOR_CREDENTIALS_INVALID(1001012029, 400, 1000),
    /** 400 invalid credentials */
    CONNECTOR_CREDENTIALS_INVALID_BARE(1001012030, 400, 1000),
    /** 400 resource not found in source system: {0} */
    CONNECTOR_RESOURCE_NOT_FOUND(1001012031, 400, 1000),
    /** 400 data source connection failed */
    CONNECTOR_FAILURE(1001012032, 400, 1000);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    DataSourceCode(int code, int httpStatus, int legacyResponseCode) {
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
