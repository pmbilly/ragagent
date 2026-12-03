package com.ragagent.channel.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.channel.domain.ImChannelEntity;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * im_channels 仓储。
 *
 * <p>自定义 SQL 的 credentials jsonb 由 XML resultMap 挂
 * {@code ImCredentialsTypeHandler}（读）与参数 TypeHandler（写）；SQL 在
 * {@code resources/mapper/channel/ImChannelMapper.xml}。跨 agent 列表已收回本表查询，
 * agent 名称由 agentmanagement {@code AgentLookup} 补齐。</p>
 */
@Mapper
public interface ImChannelMapper extends BaseMapper<ImChannelEntity> {

    /** 按 id + 租户取一行（update/toggle 用）。 */
    ImChannelEntity getByIdAndTenant(@Param("id") Long id, @Param("tenantId") long tenantId);

    /** 按 id 取一行（回调面用）：无租户过滤。 */
    ImChannelEntity getById(@Param("id") Long id);

    /** LoadAndStartChannels 的启动读取（enabled 且未软删）。 */
    List<ImChannelEntity> listEnabled();

    /** 按 agent 列出，created_at DESC。 */
    List<ImChannelEntity> listByAgent(@Param("agentId") String agentId,
            @Param("tenantId") long tenantId);

    /** 按租户列出，created_at DESC（跨 agent 列表的本表查询）。 */
    List<ImChannelEntity> listByTenant(@Param("tenantId") long tenantId);

    /** bot_identity 查重（部分唯一索引的查询形态）。 */
    ImChannelEntity findByBotIdentity(@Param("botIdentity") String botIdentity,
            @Param("excludeId") Long excludeId);

    /** 插入（前置列已由 service 备齐）。 */
    void insertChannel(@Param("e") ImChannelEntity e);

    /** 全列更新（保存钩子算好的 bot_identity 一并落列）。 */
    int saveChannel(@Param("e") ImChannelEntity e);

    /** 软删；影响 0 行 → 上层报 "channel not found"。 */
    int softDelete(@Param("id") Long id, @Param("tenantId") long tenantId,
            @Param("now") OffsetDateTime now);

    /** 按 agent 硬删仍未软删的行（agent 删除流程的依赖口）。 */
    int deleteHardByAgent(@Param("agentId") String agentId, @Param("tenantId") long tenantId);
}
