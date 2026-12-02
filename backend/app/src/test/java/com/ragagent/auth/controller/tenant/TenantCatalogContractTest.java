package com.ragagent.auth.controller.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.ragagent.TestSchema;
import com.ragagent.agentengine.fixtures.ContractJson;
import com.ragagent.auth.api.UserPreferences;
import com.ragagent.auth.domain.Tenant;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.mapper.TenantMapper;
import com.ragagent.auth.mapper.TenantMemberMapper;
import com.ragagent.auth.mapper.UserMapper;
import com.ragagent.fixtures.GoldenContract;
import java.time.OffsetDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 跨空间租户目录 + KV 配置分发器契约测试（5 条路由）。
 * golden：record-ct-golden.sh（67 条 ct-*；本类覆盖 flag-on 的
 * H2 自足部分，list/search 成功路径留给 A/B——依赖 dev DB 租户清单；
 * prompt-templates GET 已落地，双端逐字节一致，见下「已知不录」）。
 *
 * <p>种子与录制脚本严格一致：租户 10002 + 四人（ct-super 跨空间超管 /
 * ct-viewer / ct-self / javasysadmin 系统管理员），密码全部 Passw0rd!
 * （bcrypt 常量），成员行 joined_at 固定。</p>
 *
 * <p>录制顺序影响状态：创建族 / 每个 KV key 族各自在单个 @Test 内按录制
 * 顺序串完（@BeforeEach 重播种）。KV 族先由 ct-self 自助创建 alpha 租户
 * （响应不比 golden，只取 id），X-Tenant-ID 切过去再打 KV。</p>
 *
 * <p>掩码（两侧同掩码）：租户/设置行的数字 id、UUID（default_storage_backend_id、
 * knowledgeBaseId、last_modified_by、embeddingModelId）、时间戳、
 * apiKey 明文、parser SSRF 错误里的解析 IP（fake-ip 段每次解析可能不同）。</p>
 *
 * <p><b>已知不录</b>：parser 三条 PUT 全是 SSRF 失败路径（无成功路径 golden，
 * 见 docs §9）。GET prompt-templates 已随走查补齐——Java 侧
 * PromptTemplateCatalog 装载 vendored yaml + LocalizeTemplates 本地化，
 * 本类直接对 ct-kv-get-prompt-templates.json 断言 200 逐字节一致。</p>
 */
@SpringBootTest(properties = "ragagent.tenant.enable-cross-tenant-access=true")
@AutoConfigureMockMvc
class TenantCatalogContractTest {

    private static final String BCRYPT =
            "$2a$10$9U3ZmqQkmCqoQUZapJ1Txe5puo70IHlrnyZnSdE9LO/HUagt5exnK";
    private static final long TENANT = 10002L;
    private static final String SYS_ID = "5654050347";
    private static final String SUPER_ID = "5773083030";
    private static final String VIEWER_ID = "5667568677";
    private static final String SELF_ID = "1294750053";
    private static final String SYS_EMAIL = "java-sys-admin@ragagent.test";
    private static final String SUPER_EMAIL = "ct-super@ragagent.test";
    private static final String VIEWER_EMAIL = "ct-viewer@ragagent.test";
    private static final String SELF_EMAIL = "ct-self@ragagent.test";
    /** 录制脚本用的 dev DB 真实 embedding 模型 id（字面量写进请求体） */
    private static final String EMBEDDING_MODEL = "8085834736";

    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern DATA_ID = Pattern.compile("\"id\":(\\d+|\"[^\"]*\")");
    private static final Pattern UUID_VALUE = Pattern.compile(
            "\"([a-zA-Z_]+)\":\"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\"");

    /** 新 V1 的数字对象 ID（旧 golden 记作 <uuid>）：只掩码 ID 字段，不动 tenantId 等数字。 */
    private static final Pattern NUMERIC_USER_ID = Pattern.compile(
            "\"(userId|invitedBy|inviteeUserId|createdBy|actorUserId|targetUserId|lastModifiedBy|creatorId|embeddingModelId|summaryModelId|vectorStoreId|storageBackendId|defaultStorageBackendId|knowledgeBaseId|knowledgeId|chunkId|resourceId)\":\"(\\d+)\"");
    private static final Pattern TS_VALUE = Pattern.compile(
            "\"([a-zA-Z_]+)\":\"[2-9]\\d{3}-\\d{2}-\\d{2}T[0-9:.+\\-Z]+\"");
    private static final Pattern API_KEY = Pattern.compile("\"apiKey\":\"[^\"]*\"");
    // DNS 是否解析随环境而变（录制机 fake-IP DNS 返回 198.18/15；离线环境解析失败），
    // 两种都是 SSRF 拒绝，统一归一化到 <ssrf-host> 避免环境依赖。
    private static final Pattern SSRF_DNS_PREFIX =
            Pattern.compile("DNS resolution failed for hostname [a-z0-9.-]+example\\.com[^\"]*");
    private static final Pattern SSRF_HOSTNAME_TAIL =
            Pattern.compile("hostname [a-z0-9.-]+example\\.com[^\"]*");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private TenantMapper tenantMapper;
    @Autowired
    private TenantMemberMapper memberMapper;

    private String superTok;
    private String viewerTok;
    private String selfTok;
    private String sysTok;

    @BeforeEach
    void seed() throws Exception {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);

        Tenant tenant = new Tenant();
        tenant.setId(TENANT);
        tenant.setName("phase1-test-tenant");
        tenant.setStatus("active");
        tenantMapper.insert(tenant);

        seedUser(SYS_ID, "javasysadmin", SYS_EMAIL, false, true);
        seedUser(SUPER_ID, "ct-super", SUPER_EMAIL, true, false);
        seedUser(VIEWER_ID, "ct-viewer", VIEWER_EMAIL, false, false);
        seedUser(SELF_ID, "ct-self", SELF_EMAIL, false, false);

        seedMember(SYS_ID, TENANT, "owner");
        seedMember(SUPER_ID, TENANT, "owner");
        seedMember(VIEWER_ID, TENANT, "viewer");
        seedMember(SELF_ID, TENANT, "viewer");

        superTok = "Bearer " + login(SUPER_EMAIL);
        viewerTok = "Bearer " + login(VIEWER_EMAIL);
        selfTok = "Bearer " + login(SELF_EMAIL);
        sysTok = "Bearer " + login(SYS_EMAIL);
    }

    private void seedUser(String id, String username, String email,
                          boolean crossTenant, boolean sysAdmin) {
        User user = new User();
        user.setId(Long.valueOf(id));
        user.setUsername(username);
        user.setEmail(email);
        user.setPasswordHash(BCRYPT);
        user.setTenantId(TENANT);
        user.setIsActive(true);
        user.setCanAccessAllTenants(crossTenant);
        user.setIsSystemAdmin(sysAdmin);
        user.setPreferences(new UserPreferences());
        userMapper.insert(user);
    }

    private void seedMember(String userId, long tenantId, String role) {
        TenantMember member = new TenantMember();
        member.setUserId(Long.valueOf(userId));
        member.setTenantId(tenantId);
        member.setRole(role);
        member.setStatus("active");
        member.setJoinedAt(OffsetDateTime.parse("2026-09-01T10:03:00Z"));
        memberMapper.insert(member);
    }

    // ════════════════ 1) 创建族（录制脚本 §1-5，严格按序） ════════════════

    @Test
    void createFamilyMatchesGo() throws Exception {
        // §1 自助创建成功（alpha）+ binding 家族 + 空名 500
        MvcResult self = mockMvc.perform(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ct-alpha\",\"description\":\"alpha workspace\"}")).andReturn();
        assertEquals(201, self.getResponse().getStatus(), raw(self));
        GoldenContract.check("ct-create-self.json", TenantCatalogContractTest::mask, raw(self));

        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok, "{}"),
                400, "ct-create-binding-empty.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"" + "n".repeat(129) + "\"}"),
                400, "ct-create-binding-longname.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ok-name\",\"description\":\"" + "d".repeat(513) + "\"}"),
                400, "ct-create-binding-longdesc.json");
        // 空 body：contentType 带着但无内容（对照录制脚本的 -H 不带 -d）
        assertGolden(post("/api/admin/v1/tenants").header("Authorization", selfTok)
                        .contentType("application/json"),
                400, "ct-create-empty-body.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"  \",\"description\":\"\"}"),
                400, "ct-create-wsname-400.json");

        // §2 超管全字段路径（status 被 service 恒写 active；storageQuota 透传 12345）
        assertMasked(jsonBody(post("/api/admin/v1/tenants"), superTok,
                "{\"name\":\"ct-beta\",\"description\":\"beta workspace\","
                        + "\"storageQuota\":12345,\"status\":\"suspended\"}"),
                201, "ct-create-superuser.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), superTok,
                "{\"name\":\"\",\"description\":\"x\"}"),
                400, "ct-create-super-noname-400.json");

        // §3 配额 429（cap=1，ct-self 已 owns alpha）→ DELETE 还原
        assertMasked(jsonBody(put("/api/admin/v1/system/admin/settings/tenant.max_owned_per_user"),
                sysTok, "{\"value\":\"1\"}"), 200, "ct-set-quota.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ct-over-quota\"}"), 429, "ct-create-quota-429.json");
        assertGolden(delete("/api/admin/v1/system/admin/settings/tenant.max_owned_per_user")
                        .header("Authorization", sysTok), 200, "ct-unset-quota.json");

        // §4 self-service 关停 403（code 2005）→ 还原
        assertMasked(jsonBody(put("/api/admin/v1/system/admin/settings/tenant.self_service_creation_enabled"),
                sysTok, "{\"value\":false}"), 200, "ct-set-noss.json");
        assertGolden(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ct-blocked\"}"), 403, "ct-create-disabled.json");
        assertGolden(delete("/api/admin/v1/system/admin/settings/tenant.self_service_creation_enabled")
                        .header("Authorization", sysTok), 200, "ct-unset-noss.json");

        // §5 auto_create_api_key 兼容路径（data.api_key 明文，掩码）→ 还原
        assertMasked(jsonBody(put("/api/admin/v1/system/admin/settings/tenant.auto_create_api_key"),
                sysTok, "{\"value\":true}"), 200, "ct-set-autokey.json");
        assertMasked(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ct-gamma\",\"description\":\"gamma workspace\"}"),
                201, "ct-create-apikey.json");
        assertGolden(delete("/api/admin/v1/system/admin/settings/tenant.auto_create_api_key")
                        .header("Authorization", sysTok), 200, "ct-unset-autokey.json");
    }


    // ════════════════ 2) 创建请求校验矩阵（DTO + @Valid） ════════════════

    @Test
    void createValidationMatrix() throws Exception {
        // 码点边界：128 个 emoji（256 个 UTF-16 code unit）合法；129 个超限
        assertEquals(201, createStatus(selfTok, "{\"name\":\"" + "😀".repeat(128) + "\"}"));
        assertCreateError(selfTok, "{\"name\":\"" + "😀".repeat(129) + "\"}",
                "name: size must be between 0 and 128");
        // description 512 / 513（码点）
        assertEquals(201, createStatus(selfTok,
                "{\"name\":\"ct-desc-512\",\"description\":\"" + "d".repeat(512) + "\"}"));
        assertCreateError(selfTok,
                "{\"name\":\"ct-desc-513\",\"description\":\"" + "d".repeat(513) + "\"}",
                "description: size must be between 0 and 512");
        // JSON null 体与坏 JSON
        assertCreateError(selfTok, "null", "Request body must not be blank");
        assertCreateError(selfTok, "{not-json", "Malformed request body");
        // 字段类型错误（标量会被 Jackson 强转成字符串，对象才触发类型错）
        assertCreateError(selfTok, "{\"name\":{\"nested\":1}}", "name: type mismatch");
        // 未知字段忽略（保持既有 lenient 绑定）
        assertEquals(201, createStatus(selfTok, "{\"name\":\"ct-extra\",\"bogus\":true}"));
        // 未认证优先于请求体校验（AuthFilter 在 MVC 绑定之前拒绝）
        assertEquals(401, createStatus(null, "{\"name\":\"ct-no-auth\"}"));
    }

    private int createStatus(String token, String body) throws Exception {
        return mockMvc.perform(jsonBody(post("/api/admin/v1/tenants"), token, body))
                .andReturn().getResponse().getStatus();
    }

    private void assertCreateError(String token, String body, String expectedDetails) throws Exception {
        MvcResult r = mockMvc.perform(jsonBody(post("/api/admin/v1/tenants"), token, body)).andReturn();
        String text = r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(400, r.getResponse().getStatus(), text);
        var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(text);
        assertEquals(1001001011, node.get("code").asInt(), text);
        assertEquals(expectedDetails, node.get("data").asText(), text);
    }

    // ════════════════ 3) KV 分发器：unsupported / prompt-templates / 权限门 ═

    @Test
    void kvDispatchAndAccessMatchGo() throws Exception {
        long alpha = createAlpha();
        seedMember(VIEWER_ID, alpha, "viewer"); // 录制脚本 SQL 直种，避开成员 API

        assertGolden(get("/api/admin/v1/tenants/kv/bogus-key")
                        .header("Authorization", selfTok).header("X-Tenant-ID", alpha),
                400, "ct-kv-unsupported.json");
        // PUT prompt-templates：录制分发器本来就没有它 → 同为 400
        assertGolden(jsonBody(put("/api/admin/v1/tenants/kv/prompt-templates"), selfTok, "{}")
                        .header("X-Tenant-ID", alpha),
                400, "ct-kv-put-prompt-templates.json");
        // GET prompt-templates：走查补齐后双端 200 逐字节一致（zh-CN/en-US/ja-JP/空头
        // 四组 A/B 全 MATCH，见 docs §9 记录）。golden 即既定线格式。
        assertGolden(get("/api/admin/v1/tenants/kv/prompt-templates")
                        .header("Authorization", selfTok).header("X-Tenant-ID", alpha),
                200, "ct-kv-get-prompt-templates.json");

        // viewer 打敏感 key → 403；retrieval-config 非敏感 → viewer 可读（零值）
        assertGolden(get("/api/admin/v1/tenants/kv/web-search-config")
                        .header("Authorization", viewerTok).header("X-Tenant-ID", alpha),
                403, "ct-kv-secret-viewer.json");
        assertGolden(get("/api/admin/v1/tenants/kv/retrieval-config")
                        .header("Authorization", viewerTok).header("X-Tenant-ID", alpha),
                200, "ct-kv-ret-get-viewer.json");
    }

    // ════════════════ 4) KV web-search-config ════════════════

    @Test
    void kvWebSearchMatchesGo() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("web-search-config", alpha), 200, "ct-kv-ws-get-default.json");
        assertGolden(kvPut("web-search-config", alpha,
                "{\"max_results\":5,\"include_date\":true,\"compression_method\":\"summary\","
                        + "\"blacklist\":[\"bad.com\"],"
                        + "\"proxy_url\":\"http://proxy.local:8080\"}"),
                200, "ct-kv-ws-put.json");
        assertGolden(kvGet("web-search-config", alpha), 200, "ct-kv-ws-get-after.json");
        assertGolden(kvPut("web-search-config", alpha,
                "{\"max_results\":7,\"compression_method\":\"none\","
                        + "\"proxy_url\":\"***\"}"),
                200, "ct-kv-ws-put-preserve.json");
        assertGolden(kvPut("web-search-config", alpha, "{\"max_results\":51}"),
                400, "ct-kv-ws-put-bad51.json");
    }

    // ════════════════ 5) KV parser-engine-config（三条 PUT 全 SSRF 失败） ══

    @Test
    void kvParserMatchesGo() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("parser-engine-config", alpha), 200, "ct-kv-parser-get-default.json");
        // example.com 走 DNS：fake-ip 段每次解析的末位可能不同 → IP 掩码
        assertMasked(kvPut("parser-engine-config", alpha,
                "{\"mineru_endpoint\":\"http://mineru.example.com\",\"mineru_api_key\":\"mk-secret\","
                        + "\"mineru_model\":\"pipeline\"}"),
                400, "ct-kv-parser-put.json");
        assertGolden(kvGet("parser-engine-config", alpha), 200, "ct-kv-parser-get-after.json");
        assertMasked(kvPut("parser-engine-config", alpha,
                "{\"mineru_endpoint\":\"http://mineru2.example.com\",\"mineru_api_key\":\"***\"}"),
                400, "ct-kv-parser-put-preserve.json");
        // 字面 IP 不解析 DNS → 字节稳定
        assertGolden(kvPut("parser-engine-config", alpha,
                "{\"mineru_endpoint\":\"http://127.0.0.1:9000/x\"}"),
                400, "ct-kv-parser-put-ssrf.json");
    }

    // ════════════════ 6) KV storage-engine-config ════════════════

    @Test
    void kvStorageWriteIsMovedToBackendTable() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("storage-engine-config", alpha), 200, "ct-kv-storage-get-default.json");
        assertGolden(kvPut("storage-engine-config", alpha,
                "{\"defaultProvider\":\"minio\",\"minio\":{\"mode\":\"remote\","
                        + "\"endpoint\":\"http://minio.example.com\",\"accessKeyId\":\"AK\","
                        + "\"secretAccessKey\":\"SK\",\"bucketName\":\"b\",\"useSsl\":false,"
                        + "\"pathPrefix\":\"p\"}}"),
                405, "ct-kv-storage-put-moved.json");
        // 写入被拒后读面不变：真相源只在 storage_backends 表。
        assertGolden(kvGet("storage-engine-config", alpha), 200, "ct-kv-storage-get-default.json");
    }

    // ════════════════ 7) KV chat-history-config（enable 自动建隐藏 KB） ════

    @Test
    void kvChatHistoryMatchesGo() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("chat-history-config", alpha), 200, "ct-kv-chat-get-default.json");
        assertGolden(kvPut("chat-history-config", alpha,
                "{\"enabled\":false,\"embeddingModelId\":\"\"}"),
                200, "ct-kv-chat-put-off.json");
        // enable：自动建隐藏 KB，knowledgeBaseId 是随机 uuid（掩码）；
        // Java KnowledgeBaseQueryService 对无后端租户容忍（backend null 直接返回）
        assertMasked(kvPut("chat-history-config", alpha,
                "{\"enabled\":true,\"embeddingModelId\":\"" + EMBEDDING_MODEL + "\"}"),
                200, "ct-kv-chat-put-enable.json");
        assertMasked(kvGet("chat-history-config", alpha), 200, "ct-kv-chat-get-after.json");
        // 再次 enable：模型未变 → 沿用存量 KB（uuid 与上一条相同，掩码后对齐）
        assertMasked(kvPut("chat-history-config", alpha,
                "{\"enabled\":true,\"embeddingModelId\":\"" + EMBEDDING_MODEL + "\"}"),
                200, "ct-kv-chat-put-again.json");
    }

    // ════════════════ 8) KV retrieval-config ════════════════

    @Test
    void kvRetrievalMatchesGo() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("retrieval-config", alpha), 200, "ct-kv-ret-get-default.json");
        assertGolden(kvPut("retrieval-config", alpha,
                "{\"embeddingTopK\":20,\"vectorThreshold\":0.5,\"keywordThreshold\":0.4,"
                        + "\"rerankTopK\":5,\"rerankThreshold\":0.1,\"rerankModelId\":\"rm-1\","
                        + "\"rrfK\":60,\"rrfVectorWeight\":0.7,\"rrfKeywordWeight\":0.3}"),
                200, "ct-kv-ret-put.json");
        assertGolden(kvGet("retrieval-config", alpha), 200, "ct-kv-ret-get-after.json");
        assertGolden(kvPut("retrieval-config", alpha, "{\"vectorThreshold\":1.5}"),
                400, "ct-kv-ret-put-bad-vector.json");
        assertGolden(kvPut("retrieval-config", alpha, "{\"embeddingTopK\":201}"),
                400, "ct-kv-ret-put-bad-topk.json");
    }

    // ════════════════ 9) KV memory-config ════════════════

    @Test
    void kvMemoryMatchesGo() throws Exception {
        long alpha = createAlpha();
        assertGolden(kvGet("memory-config", alpha), 200, "ct-kv-mem-get-default.json");
        assertGolden(kvPut("memory-config", alpha,
                "{\"enabled\":true,\"writeMode\":\"auto\",\"maxItems\":500,"
                        + "\"extractDelaySeconds\":30,\"extractMinIntervalSeconds\":60,"
                        + "\"extractInstructions\":\"  记笔记  \",\"interestThreshold\":5,"
                        + "\"embeddingModelId\":\"\",\"vectorRecall\":true,"
                        + "\"retrievalConditioning\":false}"),
                200, "ct-kv-mem-put.json");
        assertGolden(kvGet("memory-config", alpha), 200, "ct-kv-mem-get-after.json");
        assertGolden(kvPut("memory-config", alpha, "{\"writeMode\":\"bogus\"}"),
                400, "ct-kv-mem-put-bad-mode.json");
        assertGolden(kvPut("memory-config", alpha, "{\"maxItems\":2001}"),
                400, "ct-kv-mem-put-bad-max.json");
        assertGolden(kvPut("memory-config", alpha, "{\"interestThreshold\":-1}"),
                400, "ct-kv-mem-put-bad-interest.json");
        assertGolden(kvPut("memory-config", alpha, "{\"extractDelaySeconds\":3601}"),
                400, "ct-kv-mem-put-bad-delay.json");
    }

    // ════════════════ 辅助 ════════════════

    /** ct-self 自助创建 alpha（录制脚本 §1 第一步），返回租户 id。 */
    private long createAlpha() throws Exception {
        MvcResult r = mockMvc.perform(jsonBody(post("/api/admin/v1/tenants"), selfTok,
                "{\"name\":\"ct-alpha\",\"description\":\"alpha workspace\"}")).andReturn();
        assertEquals(201, r.getResponse().getStatus(), raw(r));
        return extractId(raw(r));
    }

    private MockHttpServletRequestBuilder kvGet(String key, long alpha) {
        return get("/api/admin/v1/tenants/kv/" + key)
                .header("Authorization", selfTok).header("X-Tenant-ID", alpha);
    }

    private MockHttpServletRequestBuilder kvPut(String key, long alpha, String body) {
        return jsonBody(put("/api/admin/v1/tenants/kv/" + key), selfTok, body)
                .header("X-Tenant-ID", alpha);
    }

    private static long extractId(String body) {
        Matcher m = DATA_ID.matcher(body);
        assertThat(m.find()).as("创建响应应含 data.id: " + body).isTrue();
        return Long.parseLong(m.group(1));
    }

    /** 静态 golden：状态码 + 响应体逐字节。 */
    private void assertGolden(org.springframework.test.web.servlet.RequestBuilder req, int status, String goldenName)
            throws Exception {
        MvcResult r = mockMvc.perform(req).andReturn();
        assertEquals(status, r.getResponse().getStatus(), goldenName + " 状态码不符: " + raw(r));
        GoldenContract.check(goldenName, raw(r));
    }

    /** 掩码 golden：两侧同掩码后逐字节。 */
    private void assertMasked(org.springframework.test.web.servlet.RequestBuilder req, int status, String goldenName)
            throws Exception {
        MvcResult r = mockMvc.perform(req).andReturn();
        assertEquals(status, r.getResponse().getStatus(), goldenName + " 状态码不符: " + raw(r));
        GoldenContract.check(goldenName, TenantCatalogContractTest::mask, raw(r));
    }

    private String login(String email) throws Exception {
        MvcResult r = mockMvc.perform(jsonBody(post("/api/admin/v1/auth/login"), null,
                "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}")).andReturn();
        Matcher m = TOKEN.matcher(raw(r));
        assertThat(m.find()).as("login 响应应含 token: " + raw(r)).isTrue();
        return m.group(1);
    }

    private static MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder builder,
                                                          String bearer, String body) {
        if (bearer != null) {
            builder.header("Authorization", bearer);
        }
        builder.contentType("application/json");
        if (body != null) {
            builder.content(body);
        }
        return builder;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper RAW_SEMANTIC_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static String raw(MvcResult r) throws Exception {
        // PR4 语义比较：与 golden 同侧归一（非 JSON 文本原样）
        return ContractJson.semantic(RAW_SEMANTIC_MAPPER,
                r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }



    /**
     * 两侧同掩码：api_key 明文 → UUID → 时间戳 → 数字 id → SSRF 解析 IP。
     * api_key 先于 UUID（token 字母数字连字符形态不会误中 UUID 模式，顺序双保险）。
     */
    private static String mask(String s) {
        String out = API_KEY.matcher(s).replaceAll("\"apiKey\":\"<apiKey>\"");
        out = UUID_VALUE.matcher(out).replaceAll("\"$1\":\"<uuid>\"");
        out = NUMERIC_USER_ID.matcher(out).replaceAll("\"$1\":\"<uuid>\"");
        out = TS_VALUE.matcher(out).replaceAll("\"$1\":\"<ts>\"");
        out = DATA_ID.matcher(out).replaceAll("\"id\":\"<id>\"");
        out = SSRF_DNS_PREFIX.matcher(out).replaceAll("<ssrf-host>");
        out = SSRF_HOSTNAME_TAIL.matcher(out).replaceAll("<ssrf-host>");
        return out;
    }
    // ── 补测：GET /tenants/search 与 /tenants/all（2026-10-02 补齐）──

    /** search：裸分页形态 {items,total,page,pageSize}；keyword 命中与不命中两种。 */
    @org.junit.jupiter.api.Test
    void tenantSearchBarePageShape() throws Exception {
        // keyword 命中种子空间名
        var hit = mockMvc.perform(get("/api/admin/v1/tenants/search")
                        .param("keyword", "phase1-test-tenant")
                        .header("Authorization", superTok))
                .andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, hit.getResponse().getStatus());
        var node = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(hit.getResponse().getContentAsString());
        // 统一外壳下先下钻 data（旧形态无壳也通）
        if (node.isObject() && node.has("code") && node.has("data")) { node = node.get("data"); }
        org.junit.jupiter.api.Assertions.assertTrue(node.has("items") && node.has("total")
                && node.has("page") && node.has("pageSize"), "裸分页四键: " + node);
        org.junit.jupiter.api.Assertions.assertTrue(node.get("total").asInt() >= 1);
        // 条目是裸 Tenant 行（camelCase 键），无 success/data 信封
        org.junit.jupiter.api.Assertions.assertTrue(node.get("items").isArray());
        org.junit.jupiter.api.Assertions.assertTrue(
                node.get("items").get(0).has("name"),
                "条目应含 name: " + node.get("items").get(0));
        org.junit.jupiter.api.Assertions.assertFalse(
                node.has("success"), "不得有 success 键");

        // keyword 不命中 → items 空、total 0
        var miss = mockMvc.perform(get("/api/admin/v1/tenants/search")
                        .param("keyword", "no-such-tenant-keyword")
                        .header("Authorization", superTok))
                .andReturn();
        var missNode = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(miss.getResponse().getContentAsString());
        // 统一外壳下先下钻 data（旧形态无壳也通）
        if (missNode.isObject() && missNode.has("code") && missNode.has("data")) { missNode = missNode.get("data"); }
        org.junit.jupiter.api.Assertions.assertEquals(0, missNode.get("total").asInt());
        org.junit.jupiter.api.Assertions.assertTrue(missNode.get("items").isEmpty());
    }

    /** all：裸数组（跨空间访问权由守卫组承担——这里只钉形状）。 */
    @org.junit.jupiter.api.Test
    void tenantAllBareArrayShape() throws Exception {
        var res = mockMvc.perform(get("/api/admin/v1/tenants/all")
                        .header("Authorization", superTok))
                .andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, res.getResponse().getStatus());
        var node = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(res.getResponse().getContentAsString());
        // 统一外壳下先下钻 data（旧形态无壳也通）
        if (node.isObject() && node.has("code") && node.has("data")) { node = node.get("data"); }
        org.junit.jupiter.api.Assertions.assertTrue(node.isArray(), "应为裸数组: " + node);
        org.junit.jupiter.api.Assertions.assertTrue(node.size() >= 1);
    }

    // ════════════════ 10) tenants CRUD 表征（读/改/删/单列表） ════════════════

    /**
     * 表征现状（重构前钉行为，不设 golden）：单列表、读取、更新（含 trim 空白语义与
     * 全角空白）、删除、以及 PathTenantMatch 中间件的拒绝形态。全部断言来自实测，
     * 重构前后必须逐字节一致。
     */
    @org.junit.jupiter.api.Test
    void tenantCrudCharacterization() throws Exception {
        // GET /tenants：调用者活动空间的单元素列表（viewer 视角——秘密字段省略）
        var list = mockMvc.perform(get("/api/admin/v1/tenants").header("Authorization", selfTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, list.getResponse().getStatus(), raw(list));
        var listNode = dataOf(list);
        org.junit.jupiter.api.Assertions.assertTrue(listNode.has("items"), "应有 items: " + listNode);
        org.junit.jupiter.api.Assertions.assertEquals(1, listNode.get("items").size(), listNode.toString());
        var selfRow = listNode.get("items").get(0);
        org.junit.jupiter.api.Assertions.assertEquals("10002", selfRow.get("id").asText());
        org.junit.jupiter.api.Assertions.assertEquals("phase1-test-tenant", selfRow.get("name").asText());
        org.junit.jupiter.api.Assertions.assertTrue(selfRow.get("webSearchConfig").isNull(),
                "viewer 视角秘密字段应为 null: " + selfRow);

        // GET /tenants/{id}：秘密字段按角色门控——预置 web_search_config 后，
        // admin（super）可见值、viewer（self）恒 null
        jdbc.update("UPDATE tenants SET web_search_config = ? WHERE id = ?",
                "{\"max_results\":3}", TENANT);
        var got = mockMvc.perform(get("/api/admin/v1/tenants/10002").header("Authorization", superTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, got.getResponse().getStatus(), raw(got));
        org.junit.jupiter.api.Assertions.assertFalse(dataOf(got).get("webSearchConfig").isNull(),
                "admin 视角秘密字段应有值: " + dataOf(got));
        var gotViewer = mockMvc.perform(get("/api/admin/v1/tenants/10002")
                .header("Authorization", selfTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, gotViewer.getResponse().getStatus());
        org.junit.jupiter.api.Assertions.assertTrue(dataOf(gotViewer).get("webSearchConfig").isNull(),
                "viewer 视角秘密字段应为 null: " + dataOf(gotViewer));

        // 中间件拒绝形态：非数字 id → 400；合法但非本租户 id → 403
        org.junit.jupiter.api.Assertions.assertEquals(400, mockMvc.perform(
                get("/api/admin/v1/tenants/abc").header("Authorization", selfTok)).andReturn().getResponse().getStatus());
        var foreign = mockMvc.perform(get("/api/admin/v1/tenants/99999")
                .header("Authorization", selfTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(403, foreign.getResponse().getStatus(), raw(foreign));

        // 行不存在但 path==ctx：上下文解析先于 handler 失败 → 401 invalid workspace
        //（handler 的 500 record not found 经 HTTP 不可达——中间件先拦）
        jdbc.update("DELETE FROM tenants WHERE id = ?", TENANT);
        var missing = mockMvc.perform(get("/api/admin/v1/tenants/10002")
                .header("Authorization", superTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(401, missing.getResponse().getStatus(), raw(missing));
        org.junit.jupiter.api.Assertions.assertTrue(
                raw(missing).contains("invalid workspace"), raw(missing));
        tenantMapper.insert(reseedTenant());

        // PUT：首尾 Unicode 空白（含全角）裁剪后落库；响应即更新后的行
        var renamed = mockMvc.perform(jsonBody(put("/api/admin/v1/tenants/10002"), superTok,
                "{\"name\":\"  改名  \",\"description\":\" 新描述 \"}")).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, renamed.getResponse().getStatus(), raw(renamed));
        org.junit.jupiter.api.Assertions.assertEquals("改名", dataOf(renamed).get("name").asText(), raw(renamed));
        org.junit.jupiter.api.Assertions.assertEquals("新描述", dataOf(renamed).get("description").asText());

        // PUT 全角空白名 → 400 name cannot be blank（trim 后空）
        var blank = mockMvc.perform(jsonBody(put("/api/admin/v1/tenants/10002"), superTok,
                "{\"name\":\"　\"}")).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(400, blank.getResponse().getStatus(), raw(blank));
        org.junit.jupiter.api.Assertions.assertTrue(
                raw(blank).contains("name cannot be blank"), raw(blank));

        // PUT 无请求体（required=false）→ 200 不修改语义
        var noBody = mockMvc.perform(put("/api/admin/v1/tenants/10002")
                .header("Authorization", superTok).contentType("application/json")).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(200, noBody.getResponse().getStatus(), raw(noBody));
        org.junit.jupiter.api.Assertions.assertEquals("改名", dataOf(noBody).get("name").asText(), raw(noBody));

        // DELETE 自身租户 → 204 空体；随后读取同路径（path==ctx 仍过中间件）→ 500 record not found
        var deleted = mockMvc.perform(delete("/api/admin/v1/tenants/10002")
                .header("Authorization", superTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(204, deleted.getResponse().getStatus());
        // 注：MockMvc 层 204 会带 advice 包裹体的幻影内容（ApiResponse.ok(null)）；
        // 真实 HTTP 线上容器对 204 一律不带 body，故此处只钉状态码。
        var afterDelete = mockMvc.perform(get("/api/admin/v1/tenants/10002")
                .header("Authorization", superTok)).andReturn();
        org.junit.jupiter.api.Assertions.assertEquals(401, afterDelete.getResponse().getStatus(),
                raw(afterDelete));
        org.junit.jupiter.api.Assertions.assertTrue(
                raw(afterDelete).contains("invalid workspace"), raw(afterDelete));
    }

    private Tenant reseedTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(TENANT);
        tenant.setName("phase1-test-tenant");
        tenant.setStatus("active");
        return tenant;
    }

    private com.fasterxml.jackson.databind.JsonNode nodeOf(MvcResult r) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 统一外壳下钻 data（{code,message,data} → data）。 */
    private com.fasterxml.jackson.databind.JsonNode dataOf(MvcResult r) throws Exception {
        var node = nodeOf(r);
        if (node.isObject() && node.has("code") && node.has("data")) {
            return node.get("data");
        }
        return node;
    }

}
