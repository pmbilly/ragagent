package com.ragagent.retrieval.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.retrieval.api.VectorStoreAddressField;
import com.ragagent.retrieval.api.VectorStoreCatalogApi;
import com.ragagent.retrieval.api.VectorStoreEngineCatalogPort;
import com.ragagent.retrieval.api.VectorStoreEngineDescriptor;
import com.ragagent.retrieval.api.VectorStoreEngineRules;
import com.ragagent.retrieval.api.VectorStoreRequiredField;
import com.ragagent.retrieval.engine.milvus.MilvusRetrieveRepository;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 向量店引擎目录：控制面规则（必填 / SSRF 地址）+ 连通性探测 + 类型描述。
 *
 * <p>规则与运行时共用 {@link EngineFactory} 的引擎注册表（同一份引擎知识）；
 * 描述来自 {@link EngineDescriptorCatalog}（三种启用引擎的唯一权威来源）。
 * 停用引擎既无描述、也无探测分支——触碰即 {@code ENGINE_TYPE_UNSUPPORTED}。</p>
 *
 * <p><b>TestConnection 的引擎覆盖</b>：elasticsearch 走裸 HTTP GET
 * （含 basic auth、不跟随重定向、版本解析）；milvus 走 REST {@code collections/list} 探针
 * （版本恒 ""）；postgres 用 JDBC 探测。</p>
 */
public class VectorStoreEngineCatalog implements VectorStoreEngineCatalogPort, VectorStoreCatalogApi {

    private static final Logger log = LoggerFactory.getLogger(VectorStoreEngineCatalog.class);
    private static final ObjectMapper MAPPER = JsonMappers.lenient();
    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(10);

    private final SsrfGuard ssrfGuard;

    public VectorStoreEngineCatalog(SsrfGuard ssrfGuard) {
        this.ssrfGuard = ssrfGuard;
    }

    @Override
    public List<VectorStoreEngineDescriptor> descriptors() {
        return EngineDescriptorCatalog.all();
    }

    @Override
    public VectorStoreEngineRules rulesFor(String engineType) {
        EngineFactory.EngineSpec spec = EngineFactory.findSpec(engineType);
        if (spec == null) {
            return null;
        }
        List<VectorStoreRequiredField> required = spec.requiredFields().stream()
                .map(f -> new VectorStoreRequiredField(f.field(), f.engine(), f.satisfied()))
                .toList();
        List<VectorStoreAddressField> addresses = spec.controlAddressFields().stream()
                .map(f -> new VectorStoreAddressField(f.label(), f.value()))
                .toList();
        return new VectorStoreEngineRules(engineType == null ? "" : engineType, required, addresses);
    }

    /**
     * 连通性测试：成功返回探测版本（可空），
     * 失败抛 AppError（各分支均为 code 1000，
     * handler 以**双前缀**形态输出——golden vs-test-byid-connrefused 钉住）。
     */
    @Override
    public String probe(String engineType, ConnectionConfig config) {
        try {
            return switch (engineType == null ? "" : engineType) {
                case "elasticsearch" -> testElasticsearch(config);
                case "postgres" -> testPostgres(config);
                case "milvus" -> testMilvus(config);
                default -> throw BizException.of(
                        RetrievalCode.ENGINE_TYPE_UNSUPPORTED, 400, engineType);
            };
        } catch (ConnectorFailure e) {
            // 连接器给出的是面向管理员的固定诊断（非 Java 原始异常文本），作为参数保留
            throw BizException.of(RetrievalCode.CONNECTION_TEST_FAILED, 400, e.getMessage());
        }
    }

    /** 各探测器的失败载体（统一落 code 1000 AppError） */
    private static class ConnectorFailure extends RuntimeException {
        ConnectorFailure(String message) {
            super(message);
        }
    }

    // ── 各引擎探测（错误文案逐字固定，是契约） ──────────────────────────

    private String testElasticsearch(ConnectionConfig config) {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(TEST_TIMEOUT).build();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .timeout(TEST_TIMEOUT).GET();
        try {
            builder.uri(URI.create(config.addr));
        } catch (RuntimeException e) {
            throw new ConnectorFailure("failed to create elasticsearch request: invalid address");
        }
        if (config.username != null && !config.username.isEmpty()) {
            String token = Base64.getEncoder().encodeToString(
                    (config.username + ":" + (config.password == null ? "" : config.password))
                            .getBytes(StandardCharsets.UTF_8));
            builder.header("Authorization", "Basic " + token);
        }
        HttpResponse<String> resp;
        try {
            resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new ConnectorFailure("failed to connect to elasticsearch: connection refused or authentication failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConnectorFailure("failed to connect to elasticsearch: connection refused or authentication failed");
        }
        if (resp.statusCode() != 200) {
            throw new ConnectorFailure("failed to connect to elasticsearch: authentication failed or server error");
        }
        try {
            JsonNode root = MAPPER.readTree(resp.body());
            JsonNode number = root.path("version").path("number");
            return number.isMissingNode() ? "" : number.asText("");
        } catch (Exception e) {
            return ""; // connected but version unparseable
        }
    }

    private String testPostgres(ConnectionConfig config) {
        if (config.useDefaultConnection) {
            return ""; // 默认连接恒可达；无 handle 查版本
        }
        String addr = config.addr == null ? "" : config.addr;
        String jdbcUrl = addr.startsWith("jdbc:")
                ? addr
                : "jdbc:postgresql://" + addr.replaceFirst("^postgres(ql)?://", "");
        try (var conn = java.sql.DriverManager.getConnection(jdbcUrl,
                config.username == null ? "" : config.username,
                config.password == null ? "" : config.password)) {
            var rs = conn.createStatement().executeQuery("SHOW server_version");
            return rs.next() ? rs.getString(1) : "";
        } catch (Exception e) {
            throw new ConnectorFailure("failed to connect to postgres: connection refused or authentication failed");
        }
    }

    /**
     * milvus 探测：走 REST v2 客户端 {@code collections/list} 探针
     * （连通性 + 认证都验到），仍返回 ""（Milvus 无版本端点）。
     */
    private String testMilvus(ConnectionConfig config) {
        try {
            return MilvusRetrieveRepository.testConnection(
                    config.addr, config.username, config.password, config.database, ssrfGuard);
        } catch (RuntimeException e) {
            log.warn("Milvus connection test failed", e);
            throw new ConnectorFailure(
                    "failed to connect to milvus: connection refused or server unreachable");
        }
    }
}
