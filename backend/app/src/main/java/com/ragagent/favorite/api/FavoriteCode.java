package com.ragagent.favorite.api;

import com.ragagent.framework.error.DomainCode;

/**
 * favorite 域业务码（模块号 016）：用户收藏条目的增删查。
 */
public enum FavoriteCode implements DomainCode {

    /** 400 invalid request body */
    INVALID_REQUEST_BODY(1001016001, 400, 1000),
    /** 401 user ID not found */
    USER_ID_REQUIRED(1001016002, 401, 1001),
    /** 401 workspace ID not found */
    WORKSPACE_ID_REQUIRED(1001016003, 401, 1001),
    /** 400 invalid favorite resource type */
    INVALID_RESOURCE_TYPE(1001016004, 400, 1000),
    /** 400 favorite resource id is required */
    RESOURCE_ID_REQUIRED(1001016005, 400, 1000);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    FavoriteCode(int code, int httpStatus, int legacyResponseCode) {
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
