package com.ragagent.channel.repository;

import com.ragagent.channel.domain.ChannelWithAgent;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.mapper.ImChannelMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** IM 渠道仓储门面（方法为 {@link ImChannelMapper} 的薄转发）。 */
@Repository
public class ImChannelRepository {

    private final ImChannelMapper mapper;

    public ImChannelRepository(ImChannelMapper mapper) {
        this.mapper = mapper;
    }

    public ImChannelEntity getById(String id) {
        return mapper.getById(id);
    }

    /** 回调/广播面按 id 反查归属租户：上下文尚未建立，走窄系统通道。 */
    @IgnoreTenant(purpose = "IM 回调：按渠道 id 反查归属租户（上下文尚未建立）")
    public ImChannelEntity getByIdAny(String id) {
        return mapper.getById(id);
    }

    public ImChannelEntity getByIdAndTenant(String id, long tenantId) {
        return mapper.getByIdAndTenant(id, tenantId);
    }

    @IgnoreTenant(purpose = "IM 渠道轮询：跨租户列出启用渠道")
    public List<ImChannelEntity> listEnabled() {
        return mapper.listEnabled();
    }

    public List<ImChannelEntity> listByAgent(String agentId, long tenantId) {
        return mapper.listByAgent(agentId, tenantId);
    }

    public List<ChannelWithAgent> listByTenantWithAgent(
            long tenantId, List<String> builtinIds) {
        return mapper.listByTenantWithAgent(tenantId, builtinIds);
    }

    public ImChannelEntity findByBotIdentity(String botIdentity, String excludeId) {
        return mapper.findByBotIdentity(botIdentity, excludeId);
    }

    public void insertChannel(ImChannelEntity channel) {
        mapper.insertChannel(channel);
    }

    public int saveChannel(ImChannelEntity channel) {
        return mapper.saveChannel(channel);
    }

    public int softDelete(String id, long tenantId, OffsetDateTime now) {
        return mapper.softDelete(id, tenantId, now);
    }

    public int deleteHardByAgent(String agentId, long tenantId) {
        return mapper.deleteHardByAgent(agentId, tenantId);
    }
}
