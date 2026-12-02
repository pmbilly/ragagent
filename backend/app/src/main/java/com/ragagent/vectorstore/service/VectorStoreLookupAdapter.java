package com.ragagent.vectorstore.service;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.api.VectorStoreView;
import com.ragagent.retrieval.spi.VectorStoreCatalog;
import com.ragagent.vectorstore.domain.VectorStore;
import com.ragagent.vectorstore.repository.VectorStoreRepository;
import org.springframework.stereotype.Component;

/**
 * {@link VectorStoreCatalog} 的 vectorstore 侧实现。
 *
 * <p>直接委托既有仓储的 {@code getById(tenantId, storeId)}（含其租户过滤与解密的
 * 类型处理器），不复制任何查询逻辑。</p>
 */
@Component
public class VectorStoreLookupAdapter implements VectorStoreCatalog {

    private final VectorStoreRepository repository;

    public VectorStoreLookupAdapter(VectorStoreRepository repository) {
        this.repository = repository;
    }

    @Override
    public VectorStoreView byId(long tenantId, String storeId) {
        VectorStore store = repository.getById(tenantId, IdCodec.optional(storeId, "storeId"));
        if (store == null) {
            return null;
        }
        ConnectionConfig conn = store.getConnectionConfig();
        IndexConfig idx = store.getIndexConfig();
        return new VectorStoreView(IdCodec.format(store.getId()), store.getTenantId() == null ? 0L : store.getTenantId(),
                store.getName(), store.getEngineType(), conn, idx);
    }
}
