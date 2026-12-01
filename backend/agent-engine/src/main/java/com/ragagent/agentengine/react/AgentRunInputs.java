package com.ragagent.agentengine.react;

import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.SelectedDocumentInfo;
import java.util.List;

/** 一次运行的绑定输入：知识库详情与用户 @ 选中文档。 */
public record AgentRunInputs(List<KnowledgeBaseInfo> knowledgeBases,
                             List<SelectedDocumentInfo> selectedDocs) {
}
