package com.ragagent.knowledge.task.ingest;

import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.modelruntime.api.AsrTranscriber;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;

/**
 * 音视频入库所需的依赖集合。
 *
 * <p>拆成一组是为了守住「构造器参数 ≤7」的卫生预算：转写器本身只需要
 * {@code (图片存储, 这组依赖)} 两个参数。</p>
 */
public record MediaPipelineDeps(
        ModelCatalogReader modelCatalog,
        ModelRuntime modelRuntime,
        AsrTranscriber asrTranscriber,
        KnowledgeBaseRepository kbRepository,
        KnowledgeRepository knowledgeRepository,
        FfmpegMedia media,
        int maxDurationSeconds) {
}
