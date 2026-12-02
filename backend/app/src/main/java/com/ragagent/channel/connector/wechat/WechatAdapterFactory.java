package com.ragagent.channel.connector.wechat;

import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.runtime.ImCredentials;
import com.ragagent.channel.runtime.IncomingMessage;
import com.ragagent.channel.service.im.ImChannelLifecycleService;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.SsrfGuard;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 微信（个人号）iLink 机器人渠道工厂。
 *
 * <p><b>只有长轮询</b>：不读 mode（无分支），凭据必须给 {@code bot_token} +
 * {@code ilink_bot_id}（缺任一报 "wechat credentials require bot_token and ilink_bot_id"）。</p>
 */
public class WechatAdapterFactory implements ImChannelLifecycleService.AdapterFactory {

    private final SsrfGuard ssrfGuard;
    private final String baseUrl;

    public WechatAdapterFactory(SsrfGuard ssrfGuard) {
        this(ssrfGuard, null);
    }

    /** {@code baseUrl} 非空时指向本地 stub（iLink 基址的测试口）。 */
    public WechatAdapterFactory(SsrfGuard ssrfGuard, String baseUrl) {
        this.ssrfGuard = ssrfGuard;
        this.baseUrl = baseUrl;
    }

    @Override
    public ImChannelLifecycleService.AdapterRegistration create(ImChannelEntity channel,
            BiConsumer<IncomingMessage, String> msgHandler) {
        Map<String, Object> creds = ImCredentials.parseCredentials(channel.getCredentials());

        String botToken = ImCredentials.getString(creds, "bot_token");
        String ilinkBotId = ImCredentials.getString(creds, "ilink_bot_id");
        if (botToken.isEmpty() || ilinkBotId.isEmpty()) {
            throw new IllegalArgumentException(
                    "wechat credentials require bot_token and ilink_bot_id");
        }

        WechatAdapter adapter = new WechatAdapter(botToken, ilinkBotId, baseUrl, ssrfGuard);
        WechatLongPollClient client = new WechatLongPollClient(botToken, ilinkBotId, baseUrl,
                IdCodec.format(channel.getId()),
                (msg, cid) -> msgHandler.accept(msg, cid));
        Thread thread = new Thread(client::start, "im-wechat-poll-" + IdCodec.format(channel.getId()));
        thread.setDaemon(true);
        thread.start();
        return new ImChannelLifecycleService.AdapterRegistration(adapter, client::stop);
    }
}
