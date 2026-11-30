package com.ragagent.retrieval.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 运行集合收敛：ALL 与 CONFIGURABLE 都精确等于三种启用引擎。
 */
class VectorEngineTypesTest {

    @Test
    @DisplayName("ALL / CONFIGURABLE 精确等于 postgres + elasticsearch + milvus")
    void onlyThreeEnginesAreRunnable() {
        Set<String> expected = Set.of(
                VectorEngineTypes.POSTGRES,
                VectorEngineTypes.ELASTICSEARCH,
                VectorEngineTypes.MILVUS);

        assertEquals(expected, VectorEngineTypes.ALL);
        assertEquals(expected, VectorEngineTypes.CONFIGURABLE);
    }

    @Test
    @DisplayName("停用引擎常量仍在（仅供源码编译），但不在运行集合")
    void disabledConstantsAreNotRunnable() {
        for (String disabled : Set.of(VectorEngineTypes.SQLITE, VectorEngineTypes.OPENSEARCH,
                VectorEngineTypes.DORIS, VectorEngineTypes.QDRANT, VectorEngineTypes.WEAVIATE,
                VectorEngineTypes.TENCENT_VECTORDB)) {
            assertEquals(false, VectorEngineTypes.ALL.contains(disabled), disabled);
        }
    }
}
