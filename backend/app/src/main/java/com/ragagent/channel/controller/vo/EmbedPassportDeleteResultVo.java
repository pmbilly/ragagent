package com.ragagent.channel.controller.vo;

/**
 * 客户自助注销结果。
 */
public record EmbedPassportDeleteResultVo(boolean alreadyDeleted, int tenantsAffected,
                                          long memoriesErased, int sessionsDeleted) {
}
