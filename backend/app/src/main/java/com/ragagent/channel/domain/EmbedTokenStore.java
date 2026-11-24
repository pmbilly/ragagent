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

    /**
     * 会话绑定：渠道 + 可选客户 + 可选种类。
     *
     * <p>{@code kind} 目前只有控制台预览票一种取值 {@code #KIND_PREVIEW}——预览票在
     * {@code required} 渠道上按匿名规则放行（管理面预览不能被登录模式锁死）。
     * 存储形态逐段追加：仅渠道 {@code cid}；带客户 {@code cid|customer}；带种类
     * {@code cid|customer|p}——读取兼容任意前缀形态（历史键不变）。</p>
     */
    record SessionBinding(String channelId, String customerId, String kind) {

        /** 控制台预览票种类标记。 */
        public static final String KIND_PREVIEW = "p";

        public SessionBinding {
            channelId = channelId == null ? "" : channelId;
            customerId = customerId == null ? "" : customerId;
            kind = kind == null ? "" : kind;
        }

        /** 兼容旧两参构造（无种类）。 */
        public SessionBinding(String channelId, String customerId) {
            this(channelId, customerId, "");
        }

        /** 是否已绑定客户。 */
        public boolean hasCustomer() {
            return !customerId.isEmpty();
        }

        /** 是否控制台预览票。 */
        public boolean isPreview() {
            return KIND_PREVIEW.equals(kind);
        }

        /** 存储形态：无客户时只有渠道，避免存量键格式变化。 */
        public String toStorageValue() {
            String value = hasCustomer() ? channelId + "|" + customerId : channelId;
            return kind.isEmpty() ? value : value + "|" + kind;
        }

        /** 解析存储值：单段=仅渠道；两段=渠道|客户；三段=渠道|客户|种类。 */
        public static SessionBinding parse(String raw) {
            String text = raw == null ? "" : raw.trim();
            if (text.isEmpty()) {
                return null;
            }
            String[] parts = text.split("\\|", -1);
            if (parts.length == 1) {
                return new SessionBinding(parts[0], "");
            }
            if (parts.length == 2) {
                return new SessionBinding(parts[0], parts[1]);
            }
            return new SessionBinding(parts[0], parts[1], parts[2]);
        }
    }

    /** 写入 token → 绑定，带 TTL（键 {@code embed:session:<token>}）。 */
    void put(String token, SessionBinding binding, Duration ttl);

    /** 读取：键不存在返回 null。 */
    SessionBinding get(String token);
}
