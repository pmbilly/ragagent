package com.ragagent.datasource.service.sync;

import com.ragagent.datasource.domain.DataSource;
import com.ragagent.framework.persistence.IdCodec;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 同步的自动标签解析：标签失败不致命，同步照常进行、条目只是没有标签。
 */
final class SyncAutoTags {

    private static final Logger log = LoggerFactory.getLogger(SyncAutoTags.class);

    private SyncAutoTags() {
    }

    static List<String> resolve(AutoTagProvider autoTagProvider, DataSource ds) {
        List<String> autoTagIds = new ArrayList<>();
        try {
            String tagId = autoTagProvider.findOrCreateTagId(IdCodec.format(ds.getKnowledgeBaseId()), ds.getName());
            if (tagId != null) {
                autoTagIds.add(tagId);
                log.info("[datasource] using auto-tag \"{}\" (id={}) for data source sync",
                        ds.getName(), tagId);
            }
        } catch (RuntimeException e) {
            log.warn("[datasource] failed to find/create auto-tag \"{}\" (proceeding without tag)",
                    ds.getName(), e);
        }
        return autoTagIds;
    }
}
