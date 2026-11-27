package com.ragagent.auth.api;

import com.ragagent.framework.error.DomainCode;

/**
 * system 域业务码（模块号 004）：平台管理面（系统管理员）。
 */
public enum SystemCode implements DomainCode {

    /** 400 Either userId or email is required */
    USER_LOOKUP_PARAMS(1001004001, 400, 1000),
    /** 404 User not found */
    USER_NOT_FOUND(1001004002, 404, 1003),
    /** 400 Invalid password reset request */
    PW_RESET_PARAMS(1001004003, 400, 1000),
    /** 400 Cannot reset your own password here */
    PW_RESET_SELF(1001004004, 400, 1000),
    /** 400 Invalid user creation request */
    USER_CREATE_PARAMS(1001004005, 400, 1000),
    /** 400 Invalid API key ID */
    KEY_INVALID_ID(1001004006, 400, 1000),
    /** 404 Platform API key not found */
    KEY_NOT_FOUND(1001004007, 404, 1003),
    /** 400 valid capabilities are required */
    KEY_CAPABILITIES_REQUIRED(1001004008, 400, 1010),
    /** 400 expiresAtUnix must be in the future */
    KEY_EXPIRY_FUTURE(1001004009, 400, 1010),
    /** 400 Unknown task queue */
    TASK_QUEUE_UNKNOWN(1001004010, 400, 1000),
    /** 400 Unknown task state */
    TASK_STATE_UNKNOWN(1001004011, 400, 1000),
    /** 400 Invalid queue or task ID */
    TASK_ID_INVALID(1001004012, 400, 1000),
    /** 503 Task queue is unavailable */
    TASK_QUEUE_UNAVAILABLE(1001004013, 503, 1008),
    /** 400 Invalid queue */
    TASK_QUEUE_INVALID(1001004014, 400, 1000),
    /** 400 Invalid request parameters */
    BIND_INVALID(1001004015, 400, 1000),
    /** 400 addr parameter is required */
    ADDR_REQUIRED(1001004016, 400, 1000),
    /** 400 addr must not be blank */
    ADDR_BLANK(1001004017, 400, 1000),
    /** 400 DocReader address failed SSRF validation */
    DOCREADER_SSRF(1001004018, 400, 1000),
    /** 503 DocReader connection failed */
    DOCREADER_UNREACHABLE(1001004019, 503, 1008),
    /** 400 基础密码策略不满足（管理员重置密码面） */
    PASSWORD_POLICY_BASE(1001004020, 400, 1000),
    /** 400 复杂密码策略不满足（管理员重置密码面） */
    PASSWORD_POLICY_COMPLEX(1001004021, 400, 1000);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    SystemCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
