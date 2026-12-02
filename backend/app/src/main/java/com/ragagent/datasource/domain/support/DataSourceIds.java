package com.ragagent.datasource.domain.support;

import com.ragagent.framework.persistence.IdCodec;

/** 数据源域外部字符串 ID → bigint 的边界解析（空/非法一律按"不存在"处理）。 */
public final class DataSourceIds {

    private DataSourceIds() {
    }

    public static Long optionalId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "id");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
