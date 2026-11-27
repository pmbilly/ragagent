package com.ragagent.memory.api;

import com.ragagent.framework.error.DomainCode;

/**
 * memory 域业务码（模块号 015）：记忆条目/主题/文档亲和度/设置的读取与写入。
 *
 * <p>默认兜底码按端点场景分开（文案是稳定英文，原始异常进 details 与日志）；
 * 冲突与敏感内容使用固定模板，不再透传异常 message 到 message 字段。</p>
 */
public enum MemoryCode implements DomainCode {

    // ── 校验与状态 ──

    /** 400 unsupported status */
    UNSUPPORTED_STATUS(1001015001, 400, 1000),
    /** 401 no principal in request */
    NO_PRINCIPAL(1001015002, 401, 1001),
    /** 404 memory not found */
    NOT_FOUND(1001015003, 404, 1003),
    /** 409 memory changed; reload before applying this proposal */
    CONFLICT(1001015004, 409, 1005),
    /** 400 memory: statement was sensitive material */
    SENSITIVE_CONTENT(1001015005, 400, 1000),
    /** 400 memory is disabled */
    DISABLED(1001015006, 400, 1000),

    // ── 端点兜底 ──

    /** 500 Failed to load memory settings */
    SETTINGS_LOAD_FAILED(1001015007, 500, 1007),
    /** 500 Failed to update memory settings */
    SETTINGS_UPDATE_FAILED(1001015008, 500, 1007),
    /** 500 Failed to list memories */
    LIST_FAILED(1001015009, 500, 1007),
    /** 500 Failed to create memory */
    CREATE_FAILED(1001015010, 500, 1007),
    /** 500 Failed to update memory */
    UPDATE_FAILED(1001015011, 500, 1007),
    /** 500 Failed to delete memory */
    DELETE_FAILED(1001015012, 500, 1007),
    /** 500 Failed to confirm memory */
    CONFIRM_FAILED(1001015013, 500, 1007),
    /** 500 Failed to reject memory */
    REJECT_FAILED(1001015014, 500, 1007),
    /** 500 Failed to clear memories */
    CLEAR_FAILED(1001015015, 500, 1007),
    /** 500 Failed to list topics */
    TOPIC_LIST_FAILED(1001015016, 500, 1007),
    /** 500 Failed to promote topic */
    TOPIC_PROMOTE_FAILED(1001015017, 500, 1007),
    /** 500 Failed to delete topic */
    TOPIC_DELETE_FAILED(1001015018, 500, 1007),
    /** 500 Failed to list documents */
    DOCUMENT_LIST_FAILED(1001015019, 500, 1007),
    /** 500 Failed to delete document affinity */
    DOCUMENT_AFFINITY_DELETE_FAILED(1001015020, 500, 1007),
    /** 500 Failed to export memories */
    EXPORT_FAILED(1001015021, 500, 1007),
    /** 500 Failed to consolidate memories */
    CONSOLIDATE_FAILED(1001015022, 500, 1007);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    MemoryCode(int code, int httpStatus, int legacyResponseCode) {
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
