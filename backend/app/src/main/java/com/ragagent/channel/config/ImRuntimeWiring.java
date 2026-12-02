package com.ragagent.channel.config;

import com.ragagent.channel.runtime.ImRedisRuntime;
import com.ragagent.channel.service.im.ImInboundGuard;
import com.ragagent.channel.service.im.ImOutboundFormatter;
import com.ragagent.storage.support.Resolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * IM 渠道运行时的叶节点装配：入站闸门与出站格式化器。
 *
 * <p>共享状态对象（QaQueue/运行中渠道表/stop backlog）仍由编排门面在构造期手工装配——
 * 它们需要同一实例引用，抽 Bean 会引入构造环；此处的迁移只覆盖无回引的普通对象。</p>
 */
@Configuration
public class ImRuntimeWiring {

    @Bean
    public ImInboundGuard imInboundGuard(ImRedisRuntime redisRuntime,
            @Value("${im.rate-limit-window-sec:60}") int rateLimitWindowSec,
            @Value("${im.rate-limit-max:10}") int rateLimitMax) {
        return new ImInboundGuard(redisRuntime.store(), rateLimitWindowSec, rateLimitMax);
    }

    @Bean
    public ImOutboundFormatter imOutboundFormatter(ObjectProvider<Resolver> storageResolver) {
        return new ImOutboundFormatter(storageResolver.getIfAvailable());
    }
}
