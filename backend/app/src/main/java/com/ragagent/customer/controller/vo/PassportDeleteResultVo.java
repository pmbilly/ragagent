package com.ragagent.customer.controller.vo;

/**
 * 平台级注销结果：已注销的标识重复请求回 200 + {@code alreadyDeleted=true}。
 */
public record PassportDeleteResultVo(boolean alreadyDeleted, int tenantsAffected,
                                     long memoriesErased, int sessionsDeleted) {
}
