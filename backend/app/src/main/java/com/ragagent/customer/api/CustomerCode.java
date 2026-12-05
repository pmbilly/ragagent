package com.ragagent.customer.api;

import com.ragagent.framework.error.DomainCode;

/**
 * customer 域业务码（模块号 030）：客户管理面。
 *
 * <p>序号 001-002 与通用段复用码一一对应（客户管理面是独立业务场景，
 * 不得与 framework 通用 400/404 共码）。业务码即对外响应码。</p>
 */
public enum CustomerCode implements DomainCode {

    /** 客户管理请求体不合法（400，对外码 1000）。 */
    REQUEST_BODY_INVALID(1001030001),
    /** 客户不存在（404，对外码 1003）。 */
    CUSTOMER_NOT_FOUND(1001030002),
    /** 护照不存在或 issuer 不匹配（404；不暴露跨品牌存在性）。 */
    PASSPORT_NOT_FOUND(1001030003),
    /** 客户自助注销未启用（403）。 */
    SELF_DELETE_DISABLED(1001030004);

    private final int code;

    CustomerCode(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }

}
