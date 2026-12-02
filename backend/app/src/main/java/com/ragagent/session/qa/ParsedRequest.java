package com.ragagent.session.qa;

import com.ragagent.channel.api.CreateKnowledgeQARequest;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;

/** QA 请求解析结果。 */
public record ParsedRequest(QaRequestContext reqCtx, CreateKnowledgeQARequest request) {
}
