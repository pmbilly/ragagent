package com.ragagent.datasource.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.datasource.domain.sync.SyncLog;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code sync_logs} 的基础仓储。
 *
 * <p>无软删列（{@code CleanupOldLogs} 是物理 DELETE、全局）；唯一 jsonb 列
 * {@code result} 由 XML resultMap 读、参数 TypeHandler 写；排序全显式。
 * SQL 在 {@code resources/mapper/datasource/SyncLogMapper.xml}。</p>
 */
@Mapper
public interface SyncLogMapper extends BaseMapper<SyncLog> {

    /** 按 id 取单条；未命中回 {@code null}。 */
    SyncLog selectByIdOrNull(@Param("id") Long id);

    /** 某数据源的同步日志分页，started_at DESC。 */
    List<SyncLog> selectByDataSource(@Param("dsId") Long dsId,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);

    /** 某数据源最近一条：started_at DESC, id ASC。 */
    SyncLog selectLatest(@Param("dsId") Long dsId);

    /** 统计某数据源处于给定状态的日志条数。 */
    long countByStatus(@Param("dsId") Long dsId, @Param("status") String status);

    /** 同步结束后回写结果列（列集含 updated_at）。 */
    int updateResult(@Param("log") SyncLog log, @Param("now") OffsetDateTime now);

    /** 作废某数据源的全部在途日志。 */
    int cancelPending(@Param("dsId") Long dsId,
                      @Param("status") String status,
                      @Param("running") String running,
                      @Param("pending") String pending,
                      @Param("errorMessage") String errorMessage,
                      @Param("now") OffsetDateTime now);

    /** 物理删除早于截止时刻的日志（全局、不按租户）。 */
    int deleteStartedBefore(@Param("cutoff") OffsetDateTime cutoff);

    /** 启动恢复（分布式）：running 且 started_at 过窗口的日志判失败。 */
    int failRunningStartedBefore(@Param("message") String message,
                                 @Param("now") OffsetDateTime now,
                                 @Param("cutoff") OffsetDateTime cutoff);

    /** 启动恢复（单机）：全部 running 日志判失败。 */
    int failAllRunning(@Param("message") String message, @Param("now") OffsetDateTime now);
}
