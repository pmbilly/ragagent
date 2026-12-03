package com.ragagent.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.memory.domain.extraction.MemoryExtractionSession;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code memory_extraction_sessions} 的仓储。
 *
 * <h2>⚠️ 复合主键，没有任何 {@code selectById}/{@code updateById} 路径</h2>
 * <p>主键是 {@code (tenant_id, subject_id, session_id)}。实体上只把
 * {@code sessionId} 标成 {@code @TableId}（语义上最接近业务键），
 * 但这个接口里**一条 MP 的按主键方法都不用**——全部是带完整 scope 的显式 SQL。</p>
 *
 * <h2>⚠️ 列名与 {@code MemoryMessageCursor} 的对应</h2>
 * <p>游标在 DB 里展开成 {@code cursor_at}/{@code cursor_id}
 * 两列，{@code failed_from_} / {@code failed_to_} 同理。实体里是平列字段，
 * JSON 里才是嵌套对象——所以这里的 SQL 一律用平列名。</p>
 *
 * <h2>⚠️ {@code pending} 是 H2 的保留字吗</h2>
 * <p>不是（H2 与 PG 都接受裸的 {@code pending} 作为列名），DDL 与迁移一致。</p>
 *
 * <p><b>XML 的裸 SELECT 显式写 resultMap</b>：MyBatis 的隐式驼峰映射
 * 由全局配置决定，项目里既有裸 SQL 的投影行都显式声明。</p>
 */
@Mapper
public interface MemoryExtractionSessionMapper extends BaseMapper<MemoryExtractionSession> {

    /**
     * 入队（冲突时什么都不做）：
     * 即"已经推进过的行不许被重复入队重新激活"。
     *
     * <p>插入的 {@code revision} 恒为 **1**、{@code pending} 恒为 **true**、
     * {@code cursor_at} 从主体的 {@code extract_cursor} 继承（升级边界，冻结不再推进）。</p>
     *
     * @return 1 = 真的插入了；0 = 已存在
     */
    int insertIfAbsentPostgres(@Param("r") MemoryExtractionSession row);

    /** H2 没有 {@code ON CONFLICT}——等价的条件插入。 */
    int insertIfAbsentOther(@Param("r") MemoryExtractionSession row);

    /**
     * 入队并推进（冲突时更新）：
     * {@code revision = revision + 1, pending = true, updated_at = now}。
     *
     * <p>表名限定 {@code memory_extraction_sessions.revision}——PG 的
     * {@code ON CONFLICT DO UPDATE} 右侧不加限定会歧义。</p>
     */
    int upsertBumpPostgres(@Param("r") MemoryExtractionSession row);

    /** H2：先尝试自增，没命中再插入（等价于 {@code ON CONFLICT DO UPDATE} 的净效果）。 */
    int bumpExisting(@Param("r") MemoryExtractionSession row);

    /**
     * 待处理会话列表（{@code pending = true}，按
     * {@code updated_at ASC, session_id ASC} 排序，限量）。
     *
     * <p><b>{@code updated_at ASC}</b> 是关键：它让"最早没推完的会话"先被处理，
     * 而不是让一个刚来的会话插队。</p>
     */
    List<MemoryExtractionSession> listPending(@Param("tenantId") long tenantId,
                                              @Param("subjectId") String subjectId,
                                              @Param("limit") int limit);

    /**
     * 待处理会话存在性：{@code SELECT session_id WHERE pending = true LIMIT 1}。
     *
     * <p>存在性判断按"拿到的行数 > 0"，所以返回 {@code COUNT} 即可
     * （上限 1 行，语义等价且不用拉回一行实体）。</p>
     */
    long countPendingProbe(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId);

    /** 确认/失败记录路径里按 session_id 取行。 */
    MemoryExtractionSession selectBySessionId(@Param("tenantId") long tenantId,
                                              @Param("subjectId") String subjectId,
                                              @Param("sessionId") Long sessionId);

    /**
     * 检查点：只更新这一行的游标与 pending，
     * "转动未完成的工作而不重写主体的整个历史"。
     *
     * <p>{@code failure_count}/{@code failure_code} 只在 {@code failedAt == null} 时才被重置
     * ——由调用方决定是否传这两个参数。</p>
     */
    int checkpoint(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                   @Param("sessionId") Long sessionId,
                   @Param("cursorAt") OffsetDateTime cursorAt, @Param("cursorId") Long cursorId,
                   @Param("pending") boolean pending, @Param("resetFailures") boolean resetFailures,
                   @Param("now") OffsetDateTime now);

    /**
     * 记录失败的那一条 UPDATE。
     *
     * <p><b>{@code failed_at} 是条件写的</b>：只有"重试预算耗尽"（{@code skip=true}）时
     * 才落时间戳，否则写 SQL NULL——两支分别对应
     * {@code failedAt} 传 null 与传 {@code now}。</p>
     */
    int recordFailure(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                      @Param("sessionId") Long sessionId,
                      @Param("failureCount") int failureCount, @Param("failureCode") String failureCode,
                      @Param("failedAt") OffsetDateTime failedAt,
                      @Param("failedFromAt") OffsetDateTime failedFromAt,
                      @Param("failedFromId") Long failedFromId,
                      @Param("failedToAt") OffsetDateTime failedToAt,
                      @Param("failedToId") Long failedToId,
                      @Param("now") OffsetDateTime now);
}
