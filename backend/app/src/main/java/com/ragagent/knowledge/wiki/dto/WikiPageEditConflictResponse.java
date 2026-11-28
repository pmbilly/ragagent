package com.ragagent.knowledge.wiki.dto;

import com.ragagent.knowledge.wiki.api.WikiPageUpdateResult;

/** 页面更新的乐观锁冲突体：{currentVersion,error}。 */
public record WikiPageEditConflictResponse(int currentVersion, String error)
        implements WikiPageUpdateResult {
}
