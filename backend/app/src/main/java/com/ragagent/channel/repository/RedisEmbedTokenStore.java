package com.ragagent.channel.repository;

import com.ragagent.channel.domain.EmbedTokenStore;
import com.ragagent.channel.support.EmbedTokens;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis 版 token store。键空间：{@code embed:session:<token>} → channelID，
 * TTL 30 分钟。
 */
@Component
public class RedisEmbedTokenStore implements EmbedTokenStore {

    private final StringRedisTemplate template;

    public RedisEmbedTokenStore(StringRedisTemplate template) {
        this.template = template;
    }

    @Override
    public void put(String token, SessionBinding binding, Duration ttl) {
        template.opsForValue().set(EmbedTokens.SESSION_REDIS_PREFIX + token, binding.toStorageValue(), ttl);
    }

    @Override
    public SessionBinding get(String token) {
        return SessionBinding.parse(template.opsForValue().get(EmbedTokens.SESSION_REDIS_PREFIX + token));
    }
}
