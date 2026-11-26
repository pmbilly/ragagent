package com.ragagent.channel.repository;

import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.mapper.EmbedChannelMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 嵌入渠道仓储门面（方法为 {@link EmbedChannelMapper} 的薄转发）。 */
@Repository
public class EmbedChannelRepository {

    private final EmbedChannelMapper mapper;

    public EmbedChannelRepository(EmbedChannelMapper mapper) {
        this.mapper = mapper;
    }

    public void insertChannel(EmbedChannelEntity channel) {
        mapper.insertChannel(channel);
    }

    public List<EmbedChannelEntity> listByAgent(long tenantId, String agentId) {
        return mapper.listByAgent(tenantId, agentId);
    }

    public List<EmbedChannelEntity> listByTenant(long tenantId) {
        return mapper.listByTenant(tenantId);
    }

    /** 整行写回（含 updated_at）。 */
    public void saveChannel(EmbedChannelEntity channel) {
        mapper.saveChannel(channel);
    }

    /** SSO 密钥三列的定向更新（轮换/吊销专用）；目标行不存在或已软删返回 false。 */
    public boolean updateSsoSecrets(long tenantId, EmbedChannelEntity channel) {
        return mapper.updateSsoSecrets(tenantId, channel) > 0;
    }

    public void softDelete(long tenantId, String id, OffsetDateTime now) {
        mapper.softDelete(tenantId, id, now);
    }

    /** 按 id 取（不含租户过滤；调用方自行校验归属）。 */
    @IgnoreTenant(purpose = "Embed 渠道按 id 解析：票据/预览/nginx 子请求（上下文尚未建立，归属由调用方校验）")
    public EmbedChannelEntity getById(String id) {
        return mapper.getById(id);
    }
}
