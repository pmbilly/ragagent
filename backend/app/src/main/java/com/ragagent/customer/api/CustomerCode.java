package com.ragagent.customer.api;

import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorCode;

/**
 * customer 域业务码（模块号 030）：客户管理面。
 *
 * <p>序号 001-002 与通用段复用码一一对应（客户管理面是独立业务场景，
 * 不得与 framework 通用 400/404 共码）；对外响应码经
 * {@code ErrorResponseCodeMapper} 集中映射，客户端行为不变。</p>
 */
public enum CustomerCode implements DomainCode {

    /** 客户管理请求体不合法（400，对外码 1000）。 */
    REQUEST_BODY_INVALID(1001030001, ErrorCode.BAD_REQUEST.value()),
    /** 客户不存在（404，对外码 1003）。 */
    CUSTOMER_NOT_FOUND(1001030002, ErrorCode.NOT_FOUND.value());

    private final int code;
    private final int legacyResponseCode;

    CustomerCode(int code, int legacyResponseCode) {
        this.code = code;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
