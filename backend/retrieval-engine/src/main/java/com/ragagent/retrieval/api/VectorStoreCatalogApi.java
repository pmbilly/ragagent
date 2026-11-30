package com.ragagent.retrieval.api;

import java.util.List;

/**
 * 向量库控制面目录：对外只暴露已启用的三种引擎描述。
 *
 * <p>app 的 {@code /vector-stores/types} 与前端下拉都从这里取值，
 * 不再各自维护类型清单。</p>
 */
public interface VectorStoreCatalogApi {

    /** 三种启用引擎的描述，顺序稳定（postgres、elasticsearch、milvus）。 */
    List<VectorStoreEngineDescriptor> descriptors();
}
