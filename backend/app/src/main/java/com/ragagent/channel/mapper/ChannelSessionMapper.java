package com.ragagent.channel.mapper;

import com.ragagent.channel.domain.ChannelSessionEntity;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * IM 渠道会话映射的 SQL 面（会话解析查询 + /clear 的软删）。
 * 表 DDL：迁移 000021（TestSchema 已有同形）。SQL 在
 * {@code resources/mapper/channel/ChannelSessionMapper.xml}。
 */
@Mapper
public interface ChannelSessionMapper {

    /** resolveUserSession 的查找（user 模式五元组）。 */
    ChannelSessionEntity findUserSession(@Param("platform") String platform,
            @Param("userId") String userId, @Param("chatId") String chatId,
            @Param("tenantId") long tenantId, @Param("agentId") String agentId);

    /** resolveThreadSession 的查找（thread 模式：platform+chat+thread+tenant+agent）。 */
    ChannelSessionEntity findThreadSession(@Param("platform") String platform,
            @Param("chatId") String chatId, @Param("threadId") String threadId,
            @Param("tenantId") long tenantId, @Param("agentId") String agentId);

    /** 按 session id 查（消息面反查会话来源）。 */
    ChannelSessionEntity findBySessionId(@Param("sessionId") Long sessionId);

    /** 入库前置字段由 service 层备齐（ID 空时雪花 ID、status 空兜底 active）。 */
    int insert(@Param("e") ChannelSessionEntity e, @Param("now") OffsetDateTime now);

    /** /clear 命令：软删当前映射。 */
    int softDelete(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** 同一会话的历史映射（/clear 落 LLM 上下文清理时查来源）。 */
    List<Long> findUserSessionIds(@Param("platform") String platform,
            @Param("userId") String userId, @Param("chatId") String chatId,
            @Param("tenantId") long tenantId, @Param("agentId") String agentId);
}
