package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import java.util.List;

/** 一次 FAQ 导入任务的参数（受理时生成，执行/批次层只读）。 */
record FaqImportJob(long tenantId, String taskId, String kbId, String knowledgeId,
                    String mode, boolean dryRun, long enqueuedAt, String instanceId,
                    List<FaqEntryPayload> entries) {
}
