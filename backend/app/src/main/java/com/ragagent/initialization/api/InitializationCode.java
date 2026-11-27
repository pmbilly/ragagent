package com.ragagent.initialization.api;

import com.ragagent.framework.error.DomainCode;

/**
 * initialization 域业务码（模块号 004，与 system 共用）：初始化配置的读写、
 * 模型连通性测试与文本关系提取测试。
 */
public enum InitializationCode implements DomainCode {

    // ── 配置读写 ──

    /** 400 invalid form parameters */
    FORM_PARSE_FAILED(1001004022, 400, 1000),
    /** 404 knowledge base not found */
    KB_NOT_FOUND(1001004023, 404, 1003),
    /** 400 knowledge base already contains files; the embedding model cannot be changed */
    KB_HAS_FILES(1001004024, 400, 1000),
    /** 403 must own the resource or have the required role */
    OWNERSHIP_REQUIRED(1001004025, 403, 1002),
    /** 400 storage backend is unavailable */
    STORAGE_BACKEND_UNAVAILABLE(1001004026, 400, 1000),
    /** 400 Storage provider is not allowed by STORAGE_ALLOW_LIST */
    STORAGE_PROVIDER_NOT_ALLOWED(1001004027, 400, 1000),
    /** 400 LLM model not found */
    LLM_MODEL_NOT_FOUND(1001004028, 400, 1000),
    /** 400 Embedding model not found */
    EMBEDDING_MODEL_NOT_FOUND(1001004029, 400, 1000),
    /** 400 field 'llmModelId' is required */
    LLM_MODEL_ID_REQUIRED(1001004030, 400, 1000),

    // ── 模型连通性测试 ──

    /** 400 model name and Base URL are required */
    MODEL_NAME_BASE_URL_REQUIRED(1001004031, 400, 1000),
    /** 400 VLM model name and Base URL are required */
    VLM_MODEL_NAME_BASE_URL_REQUIRED(1001004032, 400, 1000),
    /** 400 COS configuration is required */
    COS_CONFIG_REQUIRED(1001004033, 400, 1000),
    /** 400 MinIO configuration is required */
    MINIO_CONFIG_REQUIRED(1001004034, 400, 1000),
    /** 400 invalid storage type */
    INVALID_STORAGE_TYPE(1001004035, 400, 1000),
    /** 400 failed to load the uploaded image */
    IMAGE_UPLOAD_FAILED(1001004036, 400, 1000),
    /** 400 only image files are allowed */
    IMAGE_ONLY(1001004037, 400, 1000),
    /** 400 image size cannot exceed {0} MB */
    IMAGE_TOO_LARGE(1001004038, 400, 1000),
    /** 400 failed to parse chunk size */
    CHUNK_SIZE_PARSE_FAILED(1001004039, 400, 1000),
    /** 400 failed to parse chunk overlap */
    CHUNK_OVERLAP_PARSE_FAILED(1001004040, 400, 1000),
    /** 400 failed to read image file */
    IMAGE_READ_FAILED(1001004041, 400, 1000),
    /** 400 field 'modelName' is required */
    MODEL_NAME_REQUIRED(1001004042, 400, 1000),
    /** 400 failed to fetch model: {0} */
    MODEL_FETCH_FAILED(1001004043, 400, 1000),
    /** 400 {0} failed the security check: {1}. If this address is trusted, contact operations to add the host to SSRF_WHITELIST_EXTRA on the server (exact domain / *.example.com wildcard / IP / CIDR). Example: SSRF_WHITELIST_EXTRA={2},*.example.com,10.0.0.0/8 */
    SSRF_BLOCKED(1001004044, 400, 1000),

    // ── 文本关系提取测试 ──

    /** 400 invalid text extraction request parameters */
    TEXT_EXTRACT_PARAMS_INVALID(1001004045, 400, 1000),
    /** 400 text content is required */
    TEXT_CONTENT_REQUIRED(1001004046, 400, 1000),
    /** 400 text content cannot exceed {0} characters */
    TEXT_TOO_LONG(1001004047, 400, 1000),
    /** 400 at least one relation label is required */
    RELATION_LABELS_REQUIRED(1001004048, 400, 1000),
    /** 500 text relation extraction failed */
    TEXT_EXTRACT_FAILED(1001004049, 500, 1007),
    /** 400 invalid fabri text request parameters */
    FABRI_PARAMS_INVALID(1001004050, 400, 1000),
    /** 500 failed to generate fabri text */
    FABRI_FAILED(1001004051, 500, 1007);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    InitializationCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
