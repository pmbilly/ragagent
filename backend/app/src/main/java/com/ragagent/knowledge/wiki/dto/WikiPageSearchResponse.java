package com.ragagent.knowledge.wiki.dto;

import com.ragagent.knowledge.wiki.domain.WikiPage;
import java.util.List;

/** 固定结构 {@code {"pages":[...]}}（wiki 检索）。 */
public record WikiPageSearchResponse(List<WikiPage> pages) {
}
