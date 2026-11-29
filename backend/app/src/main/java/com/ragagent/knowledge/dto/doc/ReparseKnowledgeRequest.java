package com.ragagent.knowledge.dto.doc;

import com.fasterxml.jackson.databind.JsonNode;

/** 重解析请求：缺省/空 body 表示沿用上传时的 processOverrides。 */
public record ReparseKnowledgeRequest(JsonNode processConfig) {
}
