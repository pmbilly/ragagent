package com.ragagent.channel.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.channel.domain.EmbedChannelEntity;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * embed_channels 仓储。
 *
 * <p>软删用显式 {@code deleted_at IS NULL} 条件（不用 @TableLogic）；更新是显式全列 UPDATE。
 * SQL 在 {@code resources/mapper/channel/EmbedChannelMapper.xml}：allowed_origins jsonb
 * 两向映射由 resultMap 与参数 TypeHandler 承担。</p>
 */
@Mapper
public interface EmbedChannelMapper extends BaseMapper<EmbedChannelEntity> {

    /** 按 id 查：软删行不可见。 */
    EmbedChannelEntity getById(@Param("id") Long id);

    /** 按 agent 列出：created_at DESC。 */
    List<EmbedChannelEntity> listByAgent(@Param("tenantId") long tenantId,
            @Param("agentId") String agentId);

    /** 按租户列出：created_at DESC。 */
    List<EmbedChannelEntity> listByTenant(@Param("tenantId") long tenantId);

    /** 全列插入（default:true 的零值布尔列由 service 归一后传入）。 */
    void insertChannel(@Param("e") EmbedChannelEntity e);

    /** 全列更新（含零值）。 */
    int saveChannel(@Param("e") EmbedChannelEntity e);

    /** SSO 密钥三列的定向更新（轮换/吊销专用）。 */
    int updateSsoSecrets(@Param("tenantId") long tenantId, @Param("e") EmbedChannelEntity e);

    /** 硬删（service 的删除路径走 softDelete）。 */
    int deleteHard(@Param("tenantId") long tenantId, @Param("id") Long id);

    /** 软删（deleted_at = now）。 */
    int softDelete(@Param("tenantId") long tenantId, @Param("id") Long id,
            @Param("now") OffsetDateTime now);
}
