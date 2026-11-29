package com.ragagent.mcp.dto;

/** 生成使用说明的请求体（语言可选；未知值回落简体中文）。 */
public record UsageInstructionsRequest(String language) {
}
