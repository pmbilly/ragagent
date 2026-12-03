package com.ragagent.datasource.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.datasource.domain.DataSource;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code data_sources} 的基础仓储。
 *
 * <p>三个 jsonb 列（config/last_sync_cursor/last_sync_result）的读映射由 XML
 * resultMap 显式挂 {@code PgJsonTypeHandler}；软删显式 {@code deleted_at IS NULL}
 * （不用 @TableLogic）；排序全显式。SQL 在
 * {@code resources/mapper/datasource/DataSourceMapper.xml}。</p>
 */
@Mapper
public interface DataSourceMapper extends BaseMapper<DataSource> {

    /** 按 id 取未删除行；未命中回 {@code null}。 */
    DataSource selectByIdOrNull(@Param("id") Long id);

    /** 按知识库取全部未删除行，created_at DESC；无行返回空 List。 */
    List<DataSource> selectByKnowledgeBase(@Param("kbId") Long kbId);

    /** 调度器用：status + 未删 + sync_schedule 非空，created_at DESC。 */
    List<DataSource> selectActive(@Param("status") String status);

    /** 单列更新 sync_deletions（不自动刷 updated_at）。 */
    int updateSyncDeletions(@Param("id") Long id, @Param("syncDeletions") boolean syncDeletions);

    /** 软删：SET deleted_at，不碰 updated_at。 */
    int softDeleteById(@Param("id") Long id, @Param("now") OffsetDateTime now);
}
