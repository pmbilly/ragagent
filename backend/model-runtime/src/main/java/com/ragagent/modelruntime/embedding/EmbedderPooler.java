package com.ragagent.modelruntime.embedding;

import com.ragagent.modelruntime.api.Embedder;
import java.util.List;

/**
 * 批量向量化的并发池化口。
 *
 * <p>池实现把 texts 切成
 * {@code BATCH_EMBED_SIZE} 大小的子批并发调用 {@code model.batchEmbed}。</p>
 */
public interface EmbedderPooler {

    List<float[]> batchEmbedWithPool(Embedder model, List<String> texts);
}
