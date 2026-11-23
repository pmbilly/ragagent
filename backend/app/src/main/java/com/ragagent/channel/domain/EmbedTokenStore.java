package com.ragagent.channel.domain;

import java.time.Duration;

/**
 * embed session token 的存取口。
 *
 * <p>抽成接口的原因：契约测试环境没有 Redis（测试 yml 明确声明不依赖外部 redis），
 * 而 golden 里 exchange / preview-session 必须发出可用的 {@code ems_} token（200）。
 * 生产装配是 {@code RedisEmbedTokenStore}（键空间 {@code embed:session:<token>}）；
 * 测试以 @Primary 内存实现替换。「无可用 store」由"容器里没有可用实现"承载
 * （此时 issuance 走 503 分支）。</p>
 */
public interface EmbedTokenStore {

    /** 会话绑定：渠道 + 可选客户（登录后的挂件会话带 customerId）。 */
    record SessionBinding(String channelId, String customerId) {

        public SessionBinding {
            channelId = channelId == null ? "" : channelId;
            customerId = customerId == null ? "" : customerId;
        }

        /** 是否已绑定客户。 */
        public boolean hasCustomer() {
            return !customerId.isEmpty();
        }

        /** 存储形态：无客户时只有渠道，避免存量键格式变化。 */
        public String toStorageValue() {
            return hasCustomer() ? channelId + "|" + customerId : channelId;
        }

        /** 解析存储值：单段=仅渠道；两段=渠道|客户。 */
        public static SessionBinding parse(String raw) {
            String text = raw == null ? "" : raw.trim();
            if (text.isEmpty()) {
                return null;
            }
            int sep = text.indexOf('|');
            return sep < 0
                    ? new SessionBinding(text, "")
                    : new SessionBinding(text.substring(0, sep), text.substring(sep + 1));
        }
    }

    /** 写入 token → 绑定，带 TTL（键 {@code embed:session:<token>}）。 */
    void put(String token, SessionBinding binding, Duration ttl);

    /** 读取：键不存在返回 null。 */
    SessionBinding get(String token);
}
