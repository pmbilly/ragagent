package com.ragagent.knowledge.wiki.controller.dto;

/** {@code PUT /wiki/issues/{issueId}/status} 的请求体（匿名结构，仅 status）。 */
public record WikiIssueStatusRequest(String status) {
}
