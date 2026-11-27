package com.ragagent.knowledge.dto.doc;

import jakarta.validation.constraints.NotBlank;
import java.util.List;

/** 文档移入文件夹请求。 */
public record MoveToFolderRequest(
        @NotBlank(message = "kbId: must not be blank")
        String kbId,
        List<String> knowledgeIds,
        String folderPath) {
}
