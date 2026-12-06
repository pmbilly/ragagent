package com.ragagent.channel.service.im;

import com.ragagent.agentmanagement.api.AgentChannelCleaner;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.runtime.AdapterInterfaces.Adapter;
import com.ragagent.channel.runtime.IncomingMessage;
import com.ragagent.framework.stream.StreamManager;
import jakarta.annotation.PreDestroy;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * IM 渠道生命周期入口：适配器工厂注册、渠道启动/变更/停止与按 agent 删除。
 *
 * <p>实现委托 {@link ImChannelRuntime}（运行态属主唯一）；本类只做 Spring 生命周期钩子
 * 与对外入口，不承载消息处理与 QA 编排（那些在 {@link ImTurnOrchestrator}）。
 * 钩子必须留在 Spring bean 上，否则会静默失效。</p>
 *
 * <p><b>部署角色</b>：长连接只归 worker 角色（{@code ragagent.worker-enabled=true}）。
 * api 角色跳过启动，但仍保留本 bean——渠道 CRUD 与按 agent 删除走的是同一入口。</p>
 */
@Service
public class ImChannelLifecycleService implements AgentChannelCleaner {

    private static final Logger log = LoggerFactory.getLogger(ImChannelLifecycleService.class);

    private final ImTurnOrchestrator orchestrator;
    /** 部署角色：true = worker/all（起长连接），false = api（不起）。 */
    private final boolean workerEnabled;

    public ImChannelLifecycleService(ImTurnOrchestrator orchestrator,
            @Value("${ragagent.worker-enabled:true}") boolean workerEnabled) {
        this.orchestrator = orchestrator;
        this.workerEnabled = workerEnabled;
    }

    /** 渠道启动时必须注册的平台工厂。 */
    public interface AdapterFactory {
        /** 返回适配器与停止函数（长连接的拆除柄）。webhook 型适配器 stop 可为 null。 */
        AdapterRegistration create(ImChannelEntity channel,
                BiConsumer<IncomingMessage, String> msgHandler);
    }

    public record AdapterRegistration(Adapter adapter, Runnable stop) {
    }

    public void registerAdapterFactory(String platform, AdapterFactory factory) {
        orchestrator.channelRuntime.registerAdapterFactory(platform, factory);
    }

    public Adapter adapterFor(ImChannelEntity channel) {
        return orchestrator.channelRuntime.adapterFor(channel);
    }

    public void onChannelChanged(String channelId) {
        orchestrator.channelRuntime.onChannelChanged(channelId);
    }

    /**
     * 运行时就绪后启动渠道（唯一触发入口）。
     *
     * <p>api 角色不起长连接：多副本 api 各自建连会重复收消息（选主虽能兜住，
     * 但白占连接与 leader 续期线程），且渠道配置变更经 Redis 广播到 worker 即可生效。</p>
     */
    @EventListener(ApplicationReadyEvent.class)
    public void startChannelsOnReady() {
        if (!workerEnabled) {
            log.info("[IM] api 角色（ragagent.worker-enabled=false）：跳过渠道启动");
            return;
        }
        orchestrator.channelRuntime.startChannelsOnReady();
    }

    /**
     * 运行时停止（队列 + 全部渠道 + leader 线程）。唯一停机入口。
     */
    @PreDestroy
    public void stop() {
        orchestrator.channelRuntime.stop();
    }

    /** StreamManager 延迟接（与编排门面共享同一引用；装配层注入）。 */
    public void setStreamManager(StreamManager streamManager) {
        orchestrator.setStreamManager(streamManager);
    }

    @Override
    public void deleteChannelsByAgent(String agentId, long tenantId) {
        orchestrator.channelRuntime.deleteChannelsByAgent(agentId, tenantId);
        log.info("[IM] Deleted channels for agent {} in tenant {}", agentId, tenantId);
    }
}
