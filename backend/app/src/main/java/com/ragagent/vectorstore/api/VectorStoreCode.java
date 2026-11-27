package com.ragagent.vectorstore.api;

import com.ragagent.framework.error.DomainCode;

/**
 * vectorstore 域业务码（模块号 007）：向量库 CRUD、连接测试与绑定守卫。
 */
public enum VectorStoreCode implements DomainCode {

    /** 400 invalid request body */
    INVALID_REQUEST_BODY(1001007001, 400, 1000),
    /** 401 unauthorized: workspace context missing */
    UNAUTHORIZED(1001007002, 401, 1001),
    /** 400 environment-configured vector stores cannot be modified via API */
    ENV_READONLY(1001007003, 400, 1000),
    /** 404 vector store not found */
    NOT_FOUND(1001007004, 404, 1003),
    /** 409 a vector store with the same endpoint and index already exists */
    DUPLICATE(1001007005, 409, 1005),
    /** 409 a vector store with the same endpoint and index is already configured via environment variables */
    ENV_DUPLICATE(1001007006, 409, 1005),
    /** 400 connection test failed. Ensure the server is reachable before saving. */
    CONNECTION_TEST_FAILED(1001007007, 400, 1000),
    /** 400 vector store still has {0} knowledge base(s) bound to it; unbind or delete them before removing the store */
    STILL_BOUND(1001007008, 400, 1000),
    /** 400 config payload cannot be parsed */
    CONFIG_INVALID(1001007009, 400, 1000),
    /** 400 field ''{0}'' is required */
    FIELD_REQUIRED(1001007010, 400, 1000),
    /** 400 name is required */
    NAME_REQUIRED(1001007011, 400, 1010),
    /** 400 tenant_id is required */
    TENANT_REQUIRED(1001007012, 400, 1010),
    /** 400 unsupported engine type: {0} */
    ENGINE_TYPE_UNSUPPORTED(1001007013, 400, 1010),
    /** 400 connection test is not supported for engine type: {0} */
    TEST_UNSUPPORTED(1001007014, 400, 1010);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    VectorStoreCode(int code, int httpStatus, int legacyResponseCode) {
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
