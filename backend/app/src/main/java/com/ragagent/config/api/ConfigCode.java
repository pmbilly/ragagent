package com.ragagent.config.api;

import com.ragagent.framework.error.DomainCode;

/**
 * config 装配面业务码（模块号 004，与 system 共用）：路由策略拦截器的工作区上下文校验。
 */
public enum ConfigCode implements DomainCode {

    /** 400 workspace id is required */
    WORKSPACE_ID_REQUIRED(1001004061, 400, 1010),
    /** 400 workspace id must be a positive integer */
    WORKSPACE_ID_INVALID(1001004062, 400, 1010),
    /** 401 workspace context missing */
    WORKSPACE_CONTEXT_MISSING(1001004063, 401, 1001),
    /** 403 Access denied: URL workspace does not match the active workspace */
    WORKSPACE_MISMATCH(1001004064, 403, 1002),
    /** 403 Forbidden: insufficient workspace role */
    ROLE_INSUFFICIENT(1001004065, 403, 1002),
    /** 403 Forbidden: system administrator required */
    SYSTEM_ADMIN_REQUIRED(1001004066, 403, 1002),
    /** 403 Forbidden: no route policy */
    NO_ROUTE_POLICY(1001004067, 403, 1002);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    ConfigCode(int code, int httpStatus, int legacyResponseCode) {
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
