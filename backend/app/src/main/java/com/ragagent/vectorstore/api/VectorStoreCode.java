package com.ragagent.vectorstore.api;

import com.ragagent.framework.error.DomainCode;

/**
 * vectorstore 域业务码（模块号 007）：向量库 CRUD、连接测试与绑定守卫。
 */
public enum VectorStoreCode implements DomainCode {

    /** 400 invalid request body */
    INVALID_REQUEST_BODY(1001007001, 400),
    /** 401 unauthorized: workspace context missing */
    UNAUTHORIZED(1001007002, 401),
    /** 400 environment-configured vector stores cannot be modified via API */
    ENV_READONLY(1001007003, 400),
    /** 404 vector store not found */
    NOT_FOUND(1001007004, 404),
    /** 409 a vector store with the same endpoint and index already exists */
    DUPLICATE(1001007005, 409),
    /** 409 a vector store with the same endpoint and index is already configured via environment variables */
    ENV_DUPLICATE(1001007006, 409),
    /** 400 connection test failed. Ensure the server is reachable before saving. */
    CONNECTION_TEST_FAILED(1001007007, 400),
    /** 400 vector store still has {0} knowledge base(s) bound to it; unbind or delete them before removing the store */
    STILL_BOUND(1001007008, 400),
    /** 400 config payload cannot be parsed */
    CONFIG_INVALID(1001007009, 400),
    /** 400 field ''{0}'' is required */
    FIELD_REQUIRED(1001007010, 400),
    /** 400 name is required */
    NAME_REQUIRED(1001007011, 400),
    /** 400 tenant_id is required */
    TENANT_REQUIRED(1001007012, 400),
    /** 400 unsupported engine type: {0} */
    ENGINE_TYPE_UNSUPPORTED(1001007013, 400),
    /** 400 connection test is not supported for engine type: {0} */
    TEST_UNSUPPORTED(1001007014, 400),
    /** 400 {0} is required for {1} */
    FIELD_REQUIRED_FOR_ENGINE(1001007015, 400),
    /** 400 {0} must start with a letter and contain only alphanumeric, underscore, or hyphen characters (max 128) */
    INDEX_NAME_INVALID(1001007016, 400),
    /** 400 {0} must be between {1} and {2} */
    INDEX_RANGE_INVALID(1001007017, 400),
    /** 400 knn_engine must be "lucene" or "faiss" */
    KNN_ENGINE_INVALID(1001007018, 400),
    /** 400 SSRF validation is not configured for engine type: {0} */
    SSRF_NOT_CONFIGURED(1001007019, 400),
    /** 400 vector store address failed SSRF validation: {0} */
    SSRF_BLOCKED(1001007020, 400),
    /** 400 required config fields are missing: {0} */
    CONFIG_FIELDS_REQUIRED(1001007021, 400);

    private final int code;
    private final int httpStatus;

    VectorStoreCode(int code, int httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

}
