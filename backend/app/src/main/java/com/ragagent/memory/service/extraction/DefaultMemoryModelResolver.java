package com.ragagent.memory.service.extraction;

import com.ragagent.modelruntime.api.EmbeddingPort;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelFacts;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@link MemoryModelResolver} 的默认实现：按模型 id 取运行时的聊天 / 嵌入模型实例
 * （与 {@code wiki.service.DefaultWikiModelResolver} 同款）。
 *
 * <p><b>目录读取走 L1 端口 {@link ModelCatalogReader}</b>（模型行视图 = id/name/type/status/参数），
 * 不再直接依赖模型域服务与实体。</p>
 *
 * <p><b>chat 客户端走契约端口 {@link ModelRuntime#chatClientFor}</b>（取数口径留在本类：
 * {@code findModel} 的状态闸门；构造与并发闸门装饰收在 model-runtime 一处）；
 * <b>embedding 走契约能力端口 {@link EmbeddingPort}</b>（按模型事实嵌入），单条嵌入包一层。</p>
 */
@Component
public class DefaultMemoryModelResolver implements MemoryModelResolver {

    /** embedding 模型的 type 值。 */
    static final String MODEL_TYPE_EMBEDDING = "Embedding";

    private final ModelCatalogReader modelCatalog;
    private final ModelRuntime modelRuntime;
    private final EmbeddingPort embeddingPort;

    public DefaultMemoryModelResolver(ModelCatalogReader modelCatalog,
                                      ModelRuntime modelRuntime,
                                      EmbeddingPort embeddingPort) {
        this.modelCatalog = modelCatalog;
        this.modelRuntime = modelRuntime;
        this.embeddingPort = embeddingPort;
    }

    @Override
    public LlmChatClient getChatModel(String modelId) {
        return modelRuntime.chatClientFor(modelCatalog.findModel(modelId));
    }

    @Override
    public float[] embed(String modelId, String text) throws Exception {
        ModelRowView model = modelCatalog.findModel(modelId);
        String type = model.type();
        if (!MODEL_TYPE_EMBEDDING.equals(type)) {
            // 类型闸门：非 embedding 模型直接报错，
            // 让调用方回落到字面匹配，而不是发一次注定失败的请求。
            throw new IllegalStateException(
                    "model " + modelId + " is not an embedding model (type=" + type + ")");
        }
        ModelParameters p = model.parameters();
        List<float[]> vectors = embeddingPort.embed(new ModelFacts(
                model.id(), model.name(),
                p == null || p.getBaseUrl() == null ? "" : p.getBaseUrl(),
                p == null || p.getApiKey() == null ? "" : p.getApiKey()), List.of(text));
        if (vectors == null || vectors.isEmpty()) {
            throw new IllegalStateException("embedding response carried no vector");
        }
        return vectors.get(0);
    }

    @Override
    public List<ModelRowView> listModels() {
        return modelCatalog.listModels();
    }
}
