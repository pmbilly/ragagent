package com.ragagent.knowledge.wiki.service;

import com.ragagent.knowledge.api.kb.EmbeddingModelPort;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import org.springframework.stereotype.Component;

/**
 * {@link WikiModelResolver} 的默认实现：用 Java 侧已有的部件拼出 chat / embedding 模型。
 *
 * <ul>
 *   <li>chat：{@code ModelCatalogReader.findModel}（含"downloading → 500"状态闸门，来自模型域）
 *       → {@link ModelRuntime#chatClientFor}（构造与并发闸门装饰收在 model-runtime 一处）。</li>
 *   <li>embedding：先校验模型类型确为 embedding，再复用
 *       {@link com.ragagent.knowledge.api.kb.EmbeddingModelPort}（L1 端口；实现侧仍是最小 OpenAI 兼容客户端）。</li>
 * </ul>
 *
 * <p>跨域口径与 {@code memory.service.DefaultMemoryModelResolver} 一致：只经契约面
 * （{@link ModelCatalogReader} 取行、{@link ModelRuntime} 造客户端），不出现模型族实现类型。</p>
 */
@Component
public class DefaultWikiModelResolver implements WikiModelResolver {

    private final ModelCatalogReader modelCatalog;
    private final ModelRuntime modelRuntime;
    private final EmbeddingModelPort embeddingPort;

    public DefaultWikiModelResolver(ModelCatalogReader modelCatalog,
                                    ModelRuntime modelRuntime,
                                    EmbeddingModelPort embeddingPort) {
        this.modelCatalog = modelCatalog;
        this.modelRuntime = modelRuntime;
        this.embeddingPort = embeddingPort;
    }

    @Override
    public LlmChatClient getChatModel(String modelId) {
        return modelRuntime.chatClientFor(modelCatalog.findModel(modelId));
    }

    @Override
    public WikiEmbeddingModel getEmbeddingModel(String modelId) {
        // embedding 类型闸门（非 embedding 模型抛 IllegalStateException）与
        // 模型装配在 knowledge 侧端口内完成（ModelRuntime 按 id 装配）；wiki 只拿函数式客户端。
        EmbeddingModelPort.Embedder embedder = embeddingPort.embedderFor(modelId);
        return embedder::batchEmbed;
    }
}
