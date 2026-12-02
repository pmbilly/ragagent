package com.ragagent.config;

import com.ragagent.channel.connector.dingtalk.DingtalkAdapterFactory;
import com.ragagent.channel.connector.feishu.FeishuAdapterFactory;
import com.ragagent.channel.connector.feishu.FeishuRegion;
import com.ragagent.channel.connector.mattermost.MattermostAdapterFactory;
import com.ragagent.channel.connector.qqbot.QqBotAdapterFactory;
import com.ragagent.channel.connector.slack.SlackAdapterFactory;
import com.ragagent.channel.connector.telegram.TelegramAdapterFactory;
import com.ragagent.channel.connector.wechat.WechatAdapterFactory;
import com.ragagent.channel.connector.wecom.WecomAdapterFactory;
import com.ragagent.channel.connector.yunzhijia.YunzhijiaAdapterFactory;
import com.ragagent.channel.runtime.ImTypes;
import com.ragagent.channel.service.im.ImChannelLifecycleService;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.stream.StreamManager;
import org.springframework.context.annotation.Configuration;

/**
 * IM 适配器工厂的装配。
 *
 * <p>九个渠道的出站客户端逐个落地，每落地一支在这里注册一行。当前已注册：
 * Telegram（webhook + 长轮询）。未注册的平台 {@code ImTurnOrchestrator.startChannel} 会打
 * WARN（"no adapter factory for platform"）并保持渠道未启动，绝不静默假装成功。</p>
 */
@Configuration
public class ImAdapterWiringConfig {

    /**
     * 构造器里注册（工厂是 {@code @Component}，不由本类定义——否则
     * "配置类的构造器依赖自己 @Bean 方法定义的 bean"会触发 BeanCurrentlyInCreation）。
     */
    public ImAdapterWiringConfig(ImChannelLifecycleService lifecycleService,
                                 TelegramAdapterFactory telegramAdapterFactory,
                                 SlackAdapterFactory slackAdapterFactory,
                                 QqBotAdapterFactory qqBotAdapterFactory,
                                 WecomAdapterFactory wecomAdapterFactory,
                                 org.springframework.beans.factory.ObjectProvider<
                                         SsrfGuard> ssrfGuard,
                                 StreamManager streamManager) {
        // IM 的跨实例 /stop 要写 stop 事件到 StreamManager（延迟接：装配层注入）
        lifecycleService.setStreamManager(streamManager);
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_TELEGRAM, telegramAdapterFactory);
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_SLACK, slackAdapterFactory);
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_QQBOT, qqBotAdapterFactory);
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_WECOM, wecomAdapterFactory);
        // 飞书与 Lark 是同一产品两朵隔离云：同一实现、两个平台名
        SsrfGuard guard = ssrfGuard.getIfAvailable();
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_FEISHU,
                new FeishuAdapterFactory(
                        FeishuRegion.FEISHU, guard));
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_LARK,
                new FeishuAdapterFactory(
                        FeishuRegion.LARK, guard));
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_DINGTALK,
                new DingtalkAdapterFactory(guard));
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_WECHAT,
                new WechatAdapterFactory(guard));
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_MATTERMOST,
                new MattermostAdapterFactory(guard));
        lifecycleService.registerAdapterFactory(ImTypes.PLATFORM_YUNZHIJIA,
                new YunzhijiaAdapterFactory(guard));
    }
}
