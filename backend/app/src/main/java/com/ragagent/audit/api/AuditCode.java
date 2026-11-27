package com.ragagent.audit.api;

import com.ragagent.framework.error.DomainCode;

/**
 * audit 域业务码（模块号 009）：审计流读取与知识库活动面。
 */
public enum AuditCode implements DomainCode {

    /** 404 knowledge base not found */
    KB_NOT_FOUND(1001009001, 404, 1003),
    /** 403 knowledge base activity is only available in the owner workspace */
    KB_ACTIVITY_FORBIDDEN(1001009002, 403, 1002),
    /** 403 must own the resource or have the required role */
    OWNERSHIP_REQUIRED(1001009003, 403, 1002),
    /** 500 failed to load audit logs */
    LIST_FAILED(1001009004, 500, 1007),
    /** 400 workspace id is required */
    WORKSPACE_ID_REQUIRED(1001009005, 400, 1010),
    /** 400 workspace id must be a positive integer */
    WORKSPACE_ID_INVALID(1001009006, 400, 1010);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    AuditCode(int code, int httpStatus, int legacyResponseCode) {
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
