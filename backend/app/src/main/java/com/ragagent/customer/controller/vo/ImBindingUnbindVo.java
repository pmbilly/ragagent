package com.ragagent.customer.controller.vo;

/**
 * IM 解绑结果（幂等：不存在也回 true）。
 */
public record ImBindingUnbindVo(boolean unbound) {
}
