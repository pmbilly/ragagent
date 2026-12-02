package com.ragagent.vectorstore.config;

import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.EnvStoreIds;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.vectorstore.domain.VectorStore;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * 由 RETRIEVE_DRIVER 派生的虚拟库（__env_* 前缀 id）。
 * 纯函数（env 经 {@link EnvLookup} 注入）；本部署 RETRIEVE_DRIVER 未配置 → 空列表。
 */
public final class EnvVectorStores {

    public static final String ENV_STORE_ID_PREFIX = "__env_";

    private EnvVectorStores() {
    }

    public interface EnvLookup extends UnaryOperator<String> {
    }

    public static boolean isEnvStoreId(String id) {
        // 谓词下沉 L1（L2 引擎工厂也要用），这里保留同名入口以兼容域内调用
        return EnvStoreIds.isEnvStoreId(id);
    }

    public static List<VectorStore> build(String retrieveDriver, EnvLookup env) {
        List<VectorStore> stores = new ArrayList<>();
        if (retrieveDriver == null || retrieveDriver.isEmpty()) {
            return stores;
        }
        for (String driver : retrieveDriver.split(",")) {
            String d = driver.trim();
            if (d.isEmpty()) {
                continue;
            }
            VectorStore s = forDriver(d, env);
            if (s != null) {
                stores.add(s);
            }
        }
        return stores;
    }

    public static VectorStore find(String retrieveDriver, EnvLookup env, String id) {
        for (VectorStore s : build(retrieveDriver, env)) {
            if (s.getVirtualId() != null && s.getVirtualId().equals(id)) {
                return s;
            }
        }
        return null;
    }

    private static String lookup(EnvLookup env, String key) {
        return env == null ? "" : env.apply(key);
    }

    private static VectorStore forDriver(String driver, EnvLookup env) {
        return switch (driver) {
            case "postgres" -> store("__env_postgres__", "PostgreSQL", "postgres",
                    conn(null, null, null, null, true, null, 0), null);
            case "elasticsearch_v8" -> esStore("__env_elasticsearch_v8__", "Elasticsearch v8", env);
            case "elasticsearch" -> esStore("__env_elasticsearch__", "Elasticsearch", env);
            case "milvus" -> {
                ConnectionConfig c = new ConnectionConfig();
                c.addr = lookup(env, "MILVUS_ADDRESS");
                c.username = lookup(env, "MILVUS_USERNAME");
                c.password = lookup(env, "MILVUS_PASSWORD");
                yield store("__env_milvus__", "Milvus", "milvus", c, null);
            }
            default -> throw new IllegalArgumentException(
                    "unsupported retrieval engine type: " + driver
                    + " (enabled: postgres, elasticsearch, milvus)");
        };
    }

    private static VectorStore esStore(String id, String name, EnvLookup env) {
        ConnectionConfig c = new ConnectionConfig();
        c.addr = lookup(env, "ELASTICSEARCH_ADDR");
        c.username = lookup(env, "ELASTICSEARCH_USERNAME");
        c.password = lookup(env, "ELASTICSEARCH_PASSWORD");
        IndexConfig ic = new IndexConfig();
        ic.indexName = lookup(env, "ELASTICSEARCH_INDEX");
        return store(id, name, "elasticsearch", c, ic);
    }

    private static ConnectionConfig conn(String addr, String username, String password, String apiKey,
            boolean useDefaultConnection, String host, int port) {
        ConnectionConfig c = new ConnectionConfig();
        c.addr = addr == null ? "" : addr;
        c.username = username == null ? "" : username;
        c.password = password == null ? "" : password;
        c.apiKey = apiKey == null ? "" : apiKey;
        c.useDefaultConnection = useDefaultConnection;
        c.host = host == null ? "" : host;
        c.port = port;
        return c;
    }

    private static VectorStore base(String id, String name, String engineType) {
        VectorStore s = new VectorStore();
        s.setVirtualId(id);
        s.setTenantId(0L);
        s.setName(name);
        s.setEngineType(engineType);
        return s;
    }

    private static VectorStore store(String id, String name, String engineType,
            ConnectionConfig conn, IndexConfig index) {
        VectorStore s = base(id, name, engineType);
        s.setConnectionConfig(conn == null ? new ConnectionConfig() : conn);
        s.setIndexConfig(index == null ? new IndexConfig() : index);
        return s;
    }
}
