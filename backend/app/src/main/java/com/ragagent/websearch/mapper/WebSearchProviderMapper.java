package com.ragagent.websearch.mapper;

import com.ragagent.websearch.domain.WebSearchProviderEntity;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * web_search_providers 表的数据访问。
 *
 * <p>软删走显式 {@code deleted_at IS NULL} 条件（不用 @TableLogic）。
 * List 排序 {@code created_at ASC}（vector/storage 是 DESC，此处刻意不同）。
 * SQL 在 {@code resources/mapper/websearch/WebSearchProviderMapper.xml}：
 * parameters jsonb 两向映射由 resultMap 与参数 TypeHandler 显式承担。</p>
 */
@Mapper
public interface WebSearchProviderMapper {

    WebSearchProviderEntity getById(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 列表查询：created_at ASC。 */
    List<WebSearchProviderEntity> list(@Param("tenantId") long tenantId);

    int create(@Param("p") WebSearchProviderEntity provider, @Param("now") OffsetDateTime now);

    /**
     * 全列覆盖更新：created_at 写 SQL NULL（见实体注释）、
     * deleted_at 写 NULL、updated_at 写 now。
     */
    int update(@Param("p") WebSearchProviderEntity provider, @Param("now") OffsetDateTime now);

    int delete(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 清同租户全部默认（可排除一个 id）；同语句刷新 updated_at。 */
    int clearDefault(@Param("tenantId") long tenantId, @Param("excludeId") Long excludeId);
}
