package com.ragagent.knowledge.wiki.controller.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * {@code POST /wiki/pages} 的请求体：只含业务可写字段。
 *
 * <p>id / tenantId / knowledgeBaseId / version / 时间戳 / 反向链接等由服务端生成，
 * 不再从实体直绑。</p>
 */
public record WikiPageCreateRequest(
        String slug,
        String title,
        String pageType,
        String status,
        String content,
        String summary,
        List<String> aliases,
        String parentSlug,
        String folderId,
        List<String> categoryPath,
        int sortOrder,
        JsonNode pageMetadata) {
}
