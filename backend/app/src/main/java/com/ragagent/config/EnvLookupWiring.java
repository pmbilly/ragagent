package com.ragagent.config;

import com.ragagent.vectorstore.config.EnvVectorStores;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 向量库 env 族的查找面装配。
 *
 * <p>env 键名（{@code OPENSEARCH_ADDR} / {@code QDRANT_HOST} / {@code MILVUS_ADDRESS} …）
 * 由 Spring {@code Environment} 统一解析，可被属性或命令行参数覆盖。</p>
 */
@Configuration
public class EnvLookupWiring {

    @Bean
    public EnvVectorStores.EnvLookup envVectorStoreLookup(Environment environment) {
        return environment::getProperty;
    }
}
