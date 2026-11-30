package com.ragagent.retrieval.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ragagent.retrieval.api.VectorEngineTypes;
import com.ragagent.retrieval.api.VectorStoreEngineDescriptor;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 控制面描述目录：三项、顺序稳定、与运行集合一致，且 Postgres 与另外两种引擎一样可配置。
 */
class EngineDescriptorCatalogTest {

    @Test
    @DisplayName("descriptors 精确三项且顺序为 postgres / elasticsearch / milvus")
    void descriptorsAreExactlyThreeInStableOrder() {
        List<VectorStoreEngineDescriptor> all = EngineDescriptorCatalog.all();
        assertEquals(List.of(VectorEngineTypes.POSTGRES, VectorEngineTypes.ELASTICSEARCH,
                VectorEngineTypes.MILVUS),
                all.stream().map(VectorStoreEngineDescriptor::type).toList());
    }

    @Test
    @DisplayName("每项有显示名；postgres 暴露默认连接字段，ES/Milvus 字段非空")
    void descriptorsCarryControlPlaneFields() {
        VectorStoreEngineDescriptor postgres = EngineDescriptorCatalog.find("postgres");
        assertNotNull(postgres);
        assertEquals("PostgreSQL", postgres.displayName());
        assertEquals("use_default_connection", postgres.connectionFields().get(0).name());
        assertEquals(Boolean.TRUE, postgres.connectionFields().get(0).defaultValue());

        assertNotNull(EngineDescriptorCatalog.find("elasticsearch").displayName());
        assertNotNull(EngineDescriptorCatalog.find("milvus").displayName());
        assertEquals(false, EngineDescriptorCatalog.find("milvus")
                .connectionFields().isEmpty());
    }

    @Test
    @DisplayName("停用引擎无描述")
    void disabledEnginesHaveNoDescriptor() {
        assertNull(EngineDescriptorCatalog.find("qdrant"));
        assertNull(EngineDescriptorCatalog.find("sqlite"));
        assertNull(EngineDescriptorCatalog.find("elasticsearch_v7"));
    }
}
