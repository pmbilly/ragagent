package com.ragagent.retrieval.api;

import com.ragagent.framework.error.DomainCode;

/**
 * retrieval-engine 业务码（模块号 021）：多库检索前置校验、向量库解析与连接测试。
 *
 * <p>2200/2201 是前端已消费的旧对外码，本批继续按旧值输出；检索引擎的连接失败与
 * SSRF 指引保持专用文案，不被通用内部错误覆盖。</p>
 */
public enum RetrievalCode implements DomainCode {

    /** 400 selected knowledge bases use different embedding models; multi-KB search requires every knowledge base to share a single embedding model */
    EMBEDDING_MODEL_MISMATCH(1001021001, 400, 1000),
    /** 400 vector store bound to the knowledge base is not available */
    STORE_BINDING_UNAVAILABLE(1001021002, 400, 2200),
    /** 400 tenant information missing in context */
    TENANT_CONTEXT_MISSING(1001021003, 400, 2200),
    /** 400 vector store is currently unavailable */
    STORE_UNAVAILABLE(1001021004, 400, 2201),
    /** 400 vector retrieval failed for one or more bound stores */
    STORE_RETRIEVAL_FAILED(1001021005, 400, 2201),
    /** 500 vector retrieval failed */
    INTERNAL(1001021006, 500, 1007),
    /** 400 connection test not supported for engine type: {0} */
    CONNECTION_TEST_UNSUPPORTED(1001021007, 400, 1000),
    /** 400 connection test failed */
    CONNECTION_TEST_FAILED(1001021008, 400, 1000);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    RetrievalCode(int code, int httpStatus, int legacyResponseCode) {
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
