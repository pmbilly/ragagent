package com.ragagent.retrieval.engine.elasticsearch;

import com.ragagent.framework.security.SsrfGuard;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * Elasticsearch v8 的**窄传输口**：地址/索引/认证/HTTP 往返。
 *
 * <p>搜索与索引写入协作者只持本类，不再回引整个
 * {@link ElasticsearchV8RetrieveRepository}。</p>
 */
final class ElasticsearchV8Transport {

    private final String addr;
    private final String index;
    private final String username;
    private final String password;
    private final HttpClient http;
    private volatile boolean useKeywordSuffix;

    ElasticsearchV8Transport(String addr, String index, String username, String password,
                             SsrfGuard ssrfGuard, HttpClient http) {
        String address = addr == null ? "" : addr.trim();
        while (address.endsWith("/")) {
            address = address.substring(0, address.length() - 1);
        }
        if (address.isEmpty()) {
            throw new IllegalArgumentException("elasticsearch address is required");
        }
        // 地址先过 SSRF 校验（guard 为空 = 测试口，跳过）
        if (ssrfGuard != null) {
            ssrfGuard.validateURLForSSRF(address);
        }
        this.addr = address;
        this.index = index;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.http = http;
    }

    String index() {
        return index;
    }

    /** ID 字段名：text 映射时要带 .keyword 后缀。 */
    String idField(String name) {
        return useKeywordSuffix ? name + ".keyword" : name;
    }

    boolean useKeywordSuffix() {
        return useKeywordSuffix;
    }

    void useKeywordSuffix(boolean value) {
        this.useKeywordSuffix = value;
    }

    /** 一次 HTTP 往返（状态 + 正文）。 */
    record HttpResult(int status, String body) {
    }

    HttpResult request(String method, String path, String jsonBody) throws Exception {
        return requestRaw(method, path, jsonBody,
                jsonBody == null ? null : "application/json");
    }

    HttpResult requestRaw(String method, String path, String body, String contentType)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(addr + path))
                .timeout(Duration.ofSeconds(60));
        if (!username.isEmpty() || !password.isEmpty()) {
            builder.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8)));
        }
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body,
                    StandardCharsets.UTF_8));
        }
        HttpResponse<byte[]> resp = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofByteArray());
        byte[] bytes = resp.body() == null ? new byte[0] : resp.body();
        return new HttpResult(resp.statusCode(), new String(bytes, StandardCharsets.UTF_8));
    }
}
