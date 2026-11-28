package com.ragagent.knowledge.wiki.dto;

/** 固定结构 {@code {"fixed":N,"message":"..."}}（自动修复）。 */
public record WikiAutoFixResponse(int fixed, String message) {
}
