package com.ragagent.session.qa.agent;

import com.ragagent.storage.api.ResourceCatalogPort;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * {@link AgentWebPages} 的请求级构造器：集中持有 {@link DataSource}、
 * {@link ResourceCatalogPort} 与工件收集接线；tenant/session/message 等请求级参数
 * 仍由调用方显式传入，不落共享单例字段。
 */
@Component
final class AgentWebPagesFactory {

    private final DataSource dataSource;
    private final ResourceCatalogPort resourceCatalog;
    private final ArtifactCollectorWiring artifactCollectorWiring;

    AgentWebPagesFactory(DataSource dataSource,
                         ResourceCatalogPort resourceCatalog,
                         ArtifactCollectorWiring artifactCollectorWiring) {
        this.dataSource = dataSource;
        this.resourceCatalog = resourceCatalog;
        this.artifactCollectorWiring = artifactCollectorWiring;
    }

    AgentWebPages create(long tenantId, String ownerId, String sessionId, String assistantMessageId) {
        return new AgentWebPages(dataSource, resourceCatalog,
                artifactCollectorWiring.webPageStore(), artifactCollectorWiring.webPageBinding(),
                tenantId, ownerId, sessionId, assistantMessageId);
    }
}
