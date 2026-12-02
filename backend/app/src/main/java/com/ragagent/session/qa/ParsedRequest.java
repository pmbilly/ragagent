package com.ragagent.session.qa;

import com.ragagent.channel.api.CreateKnowledgeQARequest;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;

/** QA 请求解析结果（原为 {@code KnowledgeQaController} 的内嵌 record，阶段 5 随解析器迁出）。 */
public record ParsedRequest(QaRequestContext reqCtx, CreateKnowledgeQARequest request) {
}
