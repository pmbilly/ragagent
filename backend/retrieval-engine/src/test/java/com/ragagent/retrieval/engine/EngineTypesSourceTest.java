package com.ragagent.retrieval.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.retrieval.api.VectorEngineTypes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 引擎常量单一来源：{@link EngineTypes} 中的**启用**常量必须来自契约
 * {@link VectorEngineTypes}。停用常量只为停用源码编译保留，不参与运行集合。
 */
class EngineTypesSourceTest {

    @Test
    @DisplayName("启用常量与契约 ALL 一致；停用常量不在 ALL")
    void enabledConstantsComeFromContract() {
        assertEquals(VectorEngineTypes.POSTGRES, EngineTypes.ENGINE_POSTGRES);
        assertEquals(VectorEngineTypes.ELASTICSEARCH, EngineTypes.ENGINE_ELASTICSEARCH);
        assertEquals(VectorEngineTypes.MILVUS, EngineTypes.ENGINE_MILVUS);

        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_SQLITE));
        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_OPENSEARCH));
        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_DORIS));
        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_QDRANT));
        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_WEAVIATE));
        assertTrue(!VectorEngineTypes.ALL.contains(EngineTypes.ENGINE_TENCENT_VECTORDB));
    }
}
