package com.ragagent.channel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.TestSchema;
import com.ragagent.agentengine.fixtures.ContractJson;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.domain.EmbedTokenStore;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.channel.support.EmbedTokens;
import com.ragagent.fixtures.GoldenContract;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * embed 契约测试：管理面（emb-mgmt-*）+ 公开面（emb-pub-*），golden 逐条
 * 掩码比对。golden 录制脚本：scripts/record-emb-golden.sh。
 *
 * <p>场景顺序严格按录制脚本（同请求序列有状态依赖）：
 * 管理面 → 渠道标记回填（SQL）→ 公开面。禁用态/推荐问题开关的状态转换
 * （create quirk：default:true 走 DB 默认；update 不带 allowed_origins 清空 allowlist）
 * 都发生在请求序列中间，不可拆分重放。</p>
 *
 * <p>掩码面：uuid / 时间戳 / publish token（em_…）/ session token（ems_…）/ sig。</p>
 *
 * <p><b>刻意不重放</b>：emb-pub-load-badvisitor（录制环境的 400 Bad Request 是 HTTP 服务器
 * 对畸形头行的裸拒绝，属容器层，MockMvc 不经容器解析；A/B 侧对真实栈验证）、
 * mcp-oauth-resolutions ×2 与 tool-approvals 的 gate 依赖分支（录制脚本本就未录）。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
@AutoConfigureMockMvc
@ContextConfiguration(classes = EmbedContractTest.TokenStoreTestConfig.class)
class EmbedContractTest {

    private static final String BCRYPT = "$2a$10$9U3ZmqQkmCqoQUZapJ1Txe5puo70IHlrnyZnSdE9LO/HUagt5exnK"; // Passw0rd!

    // 固定种子 id（对照录制脚本，两侧同 id）
    private static final String EMU = "5200000000000000601";
    private static final String EMV = "5200000000000000602";
    private static final String FMO = "5200000000000000701";
    private static final String AG = "5210000000000000601";
    private static final String AGP = "5210000000000000602";
    private static final String AGF = "5210000000000000701";
    private static final String KB_A = "5220000000000000601";
    private static final String KB_B = "5220000000000000602";
    private static final String KN_A = "5230000000000000601";
    private static final String KN_B = "5230000000000000602";
    private static final String KN_F = "5230000000000000701";
    private static final String CH_A = "5240000000000000601";
    private static final String CH_B = "5240000000000000602";
    private static final String CH_F = "5240000000000000701";
    private static final String SES_MAIN = "5250000000000000601";
    private static final String SES_OTHER = "5250000000000000602";
    private static final String SES_OFF = "5250000000000000603";
    private static final String MSG_DONE = "5260000000000000601";
    private static final String SSET = "5270000000000000601";
    // 历史会话列表场景（第二/三条 embed 会话 + 访客 id）
    private static final String SES_A2 = "5250000000000000604";
    private static final String SES_EMPTY = "5250000000000000605";
    private static final String SES_VB = "5250000000000000606";
    private static final String MSG_A2 = "5260000000000000602";
    private static final String MSG_VB = "5260000000000000603";
    private static final String VISITOR_A = "visitor-a-9f31";
    private static final String VISITOR_B = "visitor-b-4c72";

    private static final String AG_CONFIG = "{\"kbSelectionMode\":\"selected\",\"knowledgeBases\":"
            + "[\"" + KB_A + "\"],\"webSearchEnabled\":true,\"imageUploadEnabled\":false,"
            + "\"questionSuggestions\":{\"starters\":{\"enabled\":true,\"mode\":\"curated\","
            + "\"items\":[\"怎么 绑定 手机？\",\"如何 重置 密码？\"]}}}";
    private static final String AGP_CONFIG =
            "{\"kbSelectionMode\":\"all\",\"webSearchEnabled\":false,\"imageUploadEnabled\":false}";

    private static final Pattern TS_PATTERN = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "\"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\"");
    /** 新 V1 的数字对象 ID（旧 golden 记作 <uuid>）。 */
    private static final Pattern NUMERIC_ID_PATTERN = Pattern.compile("\"\\d{15,}\"");
    private static final Pattern PUBLISH_TOKEN_PATTERN = Pattern.compile("em_[A-Za-z0-9_-]{20,}");
    private static final Pattern SESSION_TOKEN_PATTERN = Pattern.compile("ems_[A-Za-z0-9_-]{20,}");
    private static final Pattern SSO_SECRET_PATTERN = Pattern.compile("es_[A-Za-z0-9_-]{20,}");
    private static final Pattern SIG_PATTERN = Pattern.compile("(\"sig\":\")[A-Za-z0-9_-]{20,}\"");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    private String owner;
    private String viewer;

    // ═══════════════════ 测试内替换的 token store（无 Redis 的 H2 环境） ═══════════════════

    @TestConfiguration
    static class TokenStoreTestConfig {
        @Bean
        @Primary
        EmbedTokenStore memoryTokenStore() {
            return new EmbedTokenStore() {
                private final Map<String, EmbedTokenStore.SessionBinding> store = new ConcurrentHashMap<>();

                @Override
                public void put(String token, EmbedTokenStore.SessionBinding binding, Duration ttl) {
                    store.put(token, binding);
                }

                @Override
                public EmbedTokenStore.SessionBinding get(String token) {
                    return store.get(token);
                }
            };
        }
    }

    @BeforeEach
    void seed() throws Exception {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        jdbc.execute("INSERT INTO tenants (id, name, description, business, status) VALUES "
                + "(10006, 'emb-batch-tenant', '', '', 'active'), "
                + "(10007, 'emb-foreign-tenant', '', '', 'active')");
        jdbc.update("INSERT INTO users (id, username, email, password_hash, tenant_id, is_active) VALUES "
                + "(?, 'embbatch', 'emb-batch@ragagent.test', ?, 10006, true),"
                + "(?, 'embviewer', 'emb-batch-viewer@ragagent.test', ?, 10006, true),"
                + "(?, 'embforeign', 'emb-foreign@ragagent.test', ?, 10007, true)",
                EMU, BCRYPT, EMV, BCRYPT, FMO, BCRYPT);
        jdbc.update("INSERT INTO tenant_members (user_id, tenant_id, role, status) VALUES "
                + "(?, 10006, 'owner', 'active'), (?, 10006, 'viewer', 'active'), "
                + "(?, 10007, 'owner', 'active')", EMU, EMV, FMO);
        jdbc.update("INSERT INTO custom_agents (id, name, description, avatar, is_builtin, tenant_id, "
                + "created_by, config) VALUES "
                + "(?, 'emb-agent', 'embed batch agent', '', FALSE, 10006, ?, ?), "
                + "(?, 'emb-agent-2', 'second agent', '', FALSE, 10006, ?, ?), "
                + "(?, 'foreign-agent', 'other tenant agent', '', FALSE, 10007, ?, '{}')",
                AG, EMU, AG_CONFIG, AGP, EMU, AGP_CONFIG, AGF, FMO);
        jdbc.update("INSERT INTO knowledge_bases (id, name, tenant_id, type, description, creator_id, "
                + "chunking_config, embedding_model_id, summary_model_id, created_at, updated_at) VALUES "
                + "(?, 'emb-kb-a', 10006, 'document', '', ?, '{}', NULL, NULL, "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00'), "
                + "(?, 'emb-kb-b', 10006, 'document', '', ?, '{}', NULL, NULL, "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                KB_A, EMU, KB_B, EMU);
        jdbc.update("INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, "
                + "description, source, parse_status, enable_status) VALUES "
                + "(?, 10006, ?, 'document', 'kn-a', '', 'manual', 'completed', 'enabled'), "
                + "(?, 10006, ?, 'document', 'kn-b', '', 'manual', 'completed', 'enabled'), "
                + "(?, 10007, '5220000000000000701', 'document', 'kn-f', '', "
                + "'manual', 'completed', 'enabled')",
                KN_A, KB_A, KN_B, KB_B, KN_F);
        jdbc.update("INSERT INTO chunks (id, seq_id, tenant_id, knowledge_id, knowledge_base_id, "
                + "content, chunk_type, is_enabled, flags, status, chunk_index, start_at, end_at, "
                + "metadata, created_at, updated_at) VALUES "
                + "(?, 990001, 10006, ?, ?, '允许读取的正文内容', 'text', TRUE, 1, 0, 0, 0, 8, '{}', "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00'), "
                + "(?, 990002, 10006, ?, ?, '未选中知识库的正文', 'text', TRUE, 1, 0, 0, 0, 9, '{}', "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00'), "
                + "(?, 990003, 10007, ?, '5220000000000000701', '隔壁租户的正文', "
                + "'text', TRUE, 1, 0, 0, 0, 9, '{}', '2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                CH_A, KN_A, KB_A, CH_B, KN_B, KB_B, CH_F, KN_F);
        jdbc.update("INSERT INTO sessions (id, tenant_id, title, description, user_id, created_at, "
                + "updated_at) VALUES "
                + "(?, 10006, '', 'placeholder', '', '2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00'), "
                + "(?, 10006, '', 'placeholder', '', '2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00'), "
                + "(?, 10006, '', 'placeholder', '', '2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                SES_MAIN, SES_OTHER, SES_OFF);
        jdbc.update("INSERT INTO messages (id, request_id, session_id, tenant_id, role, content, is_completed, "
                + "agent_duration_ms, channel, rendered_content, agent_id, agent_tenant_id, model_id, "
                + "execution_context, knowledge_references, mentioned_items, images, attachments, "
                + "artifacts, created_at, updated_at) VALUES "
                + "(?, 'b6f00000-0000-0000-0000-000000000601', ?, 10006, 'assistant', '已完成回答', TRUE, 0, "
                + "'', '', '', 0, NULL, '{}', '[]', '[]', '[]', '[]', '[]', "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                MSG_DONE, SES_MAIN);
        owner = "Bearer " + login("emb-batch@ragagent.test");
        viewer = "Bearer " + login("emb-batch-viewer@ragagent.test");
    }

    // ═══════════════════ 一、管理面 ═══════════════════

    @Test
    void managementFace() throws Exception {
        // 校验错误家族（顺序对照脚本）
        assertGolden(postJson("/api/admin/v1/agents/" + AG + "/embed-channels", owner,
                "{\"name\":\"no origins\"}"), 400, "emb-mgmt-create-missing-origin.json");
        assertGolden(postJson("/api/admin/v1/agents/" + AG + "/embed-channels", owner,
                "{\"name\":\"bad\",\"allowedOrigins\":[\"not a url\"]}"), 400,
                "emb-mgmt-create-bad-origin.json");
        assertGolden(postJson("/api/admin/v1/agents/ghost-agent/embed-channels", owner,
                "{\"name\":\"x\",\"allowedOrigins\":[\"https://a.example.com\"]}"), 500,
                "emb-mgmt-create-bad-agent.json");
        assertGolden(postJson("/api/admin/v1/agents/" + AGF + "/embed-channels", owner,
                "{\"name\":\"x\",\"allowedOrigins\":[\"https://a.example.com\"]}"), 500,
                "emb-mgmt-create-cross-agent.json");
        assertGolden(postJson("/api/admin/v1/agents/" + AG + "/embed-channels", owner,
                "{\"name\":\"x\",\"allowedOrigins\":[\"https://a.example.com\"],"
                        + "\"launcherIcon\":\"data:text/html;base64,PGI+\"}"), 400,
                "emb-mgmt-create-bad-icon.json");
        assertGolden(postJson("/api/admin/v1/agents/" + AG + "/embed-channels", viewer,
                "{\"name\":\"x\",\"allowedOrigins\":[\"https://a.example.com\"]}"), 403,
                "emb-mgmt-guard-viewer.json");
        assertGolden(postJson("/api/admin/v1/agents/" + AG + "/embed-channels", null,
                "{\"name\":\"x\",\"allowedOrigins\":[\"https://a.example.com\"]}"), 401,
                "emb-mgmt-noauth.json");

        // 三个 create（完整/minimal/disabled）
        MvcResult r = expect(201, postJson("/api/admin/v1/agents/" + AG + "/embed-channels", owner,
                "{\"name\":\"emb-main\",\"allowedOrigins\":[\"https://a.example.com\","
                        + "\"*.b.example.com\"],\"welcomeMessage\":\"你好\",\"rateLimitPerMinute\":500,"
                        + "\"rateLimitPerDay\":9000,\"primaryColor\":\"#0052d9\","
                        + "\"pageTitle\":\"帮助中心\",\"headerTitleMode\":\"session\","
                        + "\"showThinking\":true,\"widgetPosition\":\"bottom-left\","
                        + "\"allowWebSearch\":true,\"allowFileUpload\":true,"
                        + "\"defaultLocale\":\"zh-CN\",\"webhookUrl\":\"https://hook.example.com/embed\","
                        + "\"webhookSecret\":\"sec123\",\"authMode\":\"upgradeable\","
                        + "\"launcherIcon\":\"\"}"),
                "emb-mgmt-create.json");
        String cid = jsonPath(r, "id");
        String ptoken = jsonPath(r, "publishToken");

        r = expect(201, postJson("/api/admin/v1/agents/" + AGP + "/embed-channels", owner,
                "{\"name\":\"emb-min\",\"allowedOrigins\":[\"*\"]}"),
                "emb-mgmt-create-minimal.json");
        String cidMin = jsonPath(r, "id");
        ptokenMin = jsonPath(r, "publishToken");

        r = expect(201, postJson("/api/admin/v1/agents/" + AGP + "/embed-channels", owner,
                "{\"name\":\"emb-off\",\"allowedOrigins\":[\"https://c.example.com\"],"
                        + "\"enabled\":false,\"showSuggestedQuestions\":false}"),
                "emb-mgmt-create-disabled.json");
        String cidOff = jsonPath(r, "id");
        ptokenOff = jsonPath(r, "publishToken");

        // 匿名对照渠道（矩阵 anonymous 三格；与既有 emb-pub-exchange 的升级渠道区分）
        r = expect(201, post("/api/admin/v1/agents/" + AGP + "/embed-channels", owner,
                "{\"name\":\"emb-anon\",\"allowedOrigins\":[\"https://a.example.com\"] }"),
                "emb-mgmt-create-anon.json");
        String cidAnon = jsonPath(r, "id");
        String anonToken = jsonPath(r, "publishToken");
        r = expect(201, post("/api/admin/v1/agents/" + AGP + "/embed-channels", owner,
                "{\"name\":\"emb-req\",\"allowedOrigins\":[\"https://a.example.com\"],"
                        + "\"authMode\":\"required\"}"),
                "emb-mgmt-create-required.json");
        String cidReq = jsonPath(r, "id");
        String reqToken = jsonPath(r, "publishToken");

        // ⚠️ golden 钉死的 quirk：create 的 enabled:false / show_suggested_questions:false
        // 走 DB 默认 true；禁用态只能经 Update 达成；update 不带 allowed_origins → null 覆写
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cidOff, owner,
                "{\"enabled\":false,\"showSuggestedQuestions\":false}"), 200,
                "emb-mgmt-update-disable.json");
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cidMin, owner,
                "{\"showSuggestedQuestions\":false,\"allowedOrigins\":[\"*\"]}"), 200,
                "emb-mgmt-update-sugg-off.json");

        // 渠道标记回填（对照脚本的 SQL UPDATE；SES_MAIN 带访客 id，供历史会话列表）
        jdbc.update("UPDATE sessions SET description = ?, user_id = ?, embed_visitor_id = ? WHERE id = ?",
                "embed_channel:" + cid, "embed_session:10006:" + cid + ":" + SES_MAIN, VISITOR_A, SES_MAIN);
        jdbc.update("UPDATE sessions SET description = ?, user_id = ? WHERE id = ?",
                "embed_channel:" + cidMin, "embed_session:10006:" + cidMin + ":" + SES_OTHER, SES_OTHER);
        jdbc.update("UPDATE sessions SET description = ?, user_id = ? WHERE id = ?",
                "embed_channel:" + cidOff, "embed_session:10006:" + cidOff + ":" + SES_OFF, SES_OFF);

        String sigMain = sig(ptoken, cid, SES_MAIN);
        sigOther = sig(ptokenMin, cidMin, SES_OTHER);

        // 列表 / 详情
        assertGolden(get("/api/admin/v1/agents/" + AG + "/embed-channels", viewer), 200,
                "emb-mgmt-list-by-agent.json");
        assertGolden(get("/api/admin/v1/embed-channels", viewer), 200, "emb-mgmt-list-all.json");
        assertGolden(get("/api/admin/v1/embed-channels/" + cid, viewer), 200, "emb-mgmt-get.json");
        assertGolden(get("/api/admin/v1/embed-channels/5299999999999999999", viewer),
                404, "emb-mgmt-get-404.json");

        // authMode 写入严格校验：未知值 400（不静默回落 anonymous）
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cid, owner,
                "{\"authMode\":\"typo\"}"), 400, "emb-mgmt-update-bad-authmode.json");

        // update 家族
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cid, owner,
                "{\"name\":\"emb-main-renamed\",\"welcomeMessage\":\"欢迎回来\","
                        + "\"allowedOrigins\":[\"https://a.example.com\",\"*.b.example.com\","
                        + "\"https://c.example.com\"],\"primaryColor\":\"#1177ee\","
                        + "\"showThinking\":false}"), 200, "emb-mgmt-update.json");
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cid, owner,
                "{\"webhookUrl\":\"ftp://hook.example.com/x\"}"), 400,
                "emb-mgmt-update-bad-webhook.json");
        assertGolden(putJson("/api/admin/v1/embed-channels/5299999999999999999", owner,
                "{\"name\":\"x\"}"), 404, "emb-mgmt-update-404.json");

        // rotate → 后续公开面用新 token
        r = expect(200, post("/api/admin/v1/embed-channels/" + cid + "/rotate-token", owner, null),
                "emb-mgmt-rotate.json");
        ptoken = jsonPath(r, "publishToken");
        sigMain = sig(ptoken, cid, SES_MAIN);

        // preview / stats
        assertGolden(post("/api/admin/v1/embed-channels/" + cid + "/preview-session", viewer, null),
                200, "emb-mgmt-preview.json");
        assertGolden(post("/api/admin/v1/embed-channels/" + cidOff + "/preview-session", viewer, null),
                403, "emb-mgmt-preview-disabled.json");
        assertGolden(post("/api/admin/v1/embed-channels/5299999999999999999/preview-session",
                viewer, null), 404, "emb-mgmt-preview-404.json");
        assertGolden(get("/api/admin/v1/embed-channels/" + cid + "/stats", viewer), 200,
                "emb-mgmt-stats.json");
        assertGolden(get("/api/admin/v1/embed-channels/5299999999999999999/stats", viewer),
                404, "emb-mgmt-stats-404.json");

        // SSO 密钥：未配置回显 404 → viewer 回显被 RBAC 拒（同 guard 形态）→
        // 轮换（测试环境无 SYSTEM_AES_KEY，明文直存，密钥值掩码）→ 回显 200
        // cid 创建即自动生成密钥（upgradeable）；未配置密钥的渠道回显 404 —— 用 cidMin（anonymous）
        assertGolden(post("/api/admin/v1/embed-channels/" + cidMin + "/reveal-sso-secret", owner, null),
                404, "emb-mgmt-reveal-404.json");
        assertGolden(post("/api/admin/v1/embed-channels/" + cid + "/reveal-sso-secret", viewer, null),
                403, "emb-mgmt-guard-viewer.json");
        r = expect(200, post("/api/admin/v1/embed-channels/" + cid + "/rotate-sso-secret", owner, null),
                "emb-mgmt-rotate-sso.json");
        String ssoSecret = jsonPath(r, "ssoSecret");
        assertGolden(post("/api/admin/v1/embed-channels/" + cid + "/reveal-sso-secret", owner, null),
                200, "emb-mgmt-reveal.json");

        // 公开面（在 rotate 之后的新 token 下）
        publicFace(cid, ptoken, cidMin, cidOff, sigMain);

        // delete → 204（§1.13，无响应体）→ get-deleted
        MvcResult deleted = mockMvc.perform(delete("/api/admin/v1/embed-channels/" + cidMin, owner)).andReturn();
        assertEquals(200, deleted.getResponse().getStatus(), raw(deleted));
        assertEquals("{\"code\":0,\"data\":null,\"message\":\"ok\"}", raw(deleted), "删除必须无响应体");
        assertGolden(get("/api/admin/v1/embed-channels/" + cidMin, viewer), 404, "emb-mgmt-get-deleted.json");

        // 客户身份面用与公开面一致的凭据形态（渠道密钥 + 白名单 origin）
        customerFace(cid, "Embed " + ptoken, "https://a.example.com", ssoSecret, sigMain);
        identityFace(cid, ptoken, cidAnon, anonToken, cidReq, reqToken, "https://a.example.com");
    }

    // ═══════════════════ 五、登录模式 × 断言矩阵（cid=upgradeable / emb-anon / emb-req） ═══════════════════

    private void identityFace(String cid, String cidToken, String cidAnon, String anonToken,
                              String cidReq, String reqToken, String origin) throws Exception {
        // cid 主渠道在本方法之前已带断言换过客户票（customerFace）；这里补齐矩阵其余格子
        MvcResult r = expect(200, post("/api/admin/v1/embed-channels/" + cid + "/reveal-sso-secret",
                owner, null), "emb-mgmt-reveal.json");
        String cidSecret = jsonPath(r, "ssoSecret");
        r = expect(200, post("/api/admin/v1/embed-channels/" + cidReq + "/reveal-sso-secret",
                owner, null), "emb-mgmt-reveal.json");
        String reqSecret = jsonPath(r, "ssoSecret");
        String anonEa = "Embed " + anonToken;
        String reqEa = "Embed " + reqToken;

        // ── anonymous 三格（emb-anon）：渠道创建不带密钥，先 rotate-sso 现场配钥 ──
        assertGolden(post("/api/v1/embed/" + cidAnon + "/exchange", null, null)
                .header("Authorization", anonEa).header("Origin", origin), 200,
                "emb-pub-exchange.json");
        MvcResult rr = expect(200, post("/api/admin/v1/embed-channels/" + cidAnon + "/rotate-sso-secret",
                owner, null), "emb-mgmt-rotate-sso-anon.json");
        String anonSecret = jsonPath(rr, "ssoSecret");
        rr = expect(200, post("/api/v1/embed/" + cidAnon + "/exchange", null,
                        "{\"customerToken\":\""
                                + CustomerIdentityToken.sign(anonSecret, cidAnon, "u-x", "X", 300)
                                + "\"}")
                        .header("Authorization", anonEa).header("Origin", origin),
                "emb-pub-exchange-anon-valid.json");
        org.assertj.core.api.Assertions.assertThat(jsonPath(rr, "identityRejected")).isEqualTo("mode_anonymous");
        assertGolden(post("/api/v1/embed/" + cidAnon + "/exchange", null,
                        "{\"customerToken\":\""
                                + CustomerIdentityToken.sign(anonSecret, cidAnon, "u-x", "X", -10)
                                + "\"}")
                        .header("Authorization", anonEa).header("Origin", origin), 200,
                "emb-pub-exchange-anon-invalid.json");

        // ── upgradeable 三格（cid）：无断言 = emb-pub-exchange（既有）、有效 = emb-pub-exchange-customer（customerFace 既有）；
        // 这里只补无效降级（原因码 = expired，与 anonymous 的 mode_anonymous 区分）──
        assertGolden(post("/api/v1/embed/" + cid + "/exchange", null,
                        "{\"customerToken\":\""
                                + CustomerIdentityToken.sign(cidSecret, cid, "host-u-1", "Alice", -10)
                                + "\"}")
                        .header("Authorization", "Embed " + cidToken).header("Origin", origin), 200,
                "emb-pub-exchange-upg-invalid.json");

        // ── required 三格 ──
        assertGolden(post("/api/v1/embed/" + cidReq + "/exchange", null, null)
                .header("Authorization", reqEa).header("Origin", origin), 403,
                "emb-pub-exchange-req-nobody.json");
        assertGolden(post("/api/v1/embed/" + cidReq + "/exchange", null,
                        "{\"customerToken\":\""
                                + CustomerIdentityToken.sign(reqSecret, cidReq, "u-req", "Req", -10)
                                + "\"}")
                        .header("Authorization", reqEa).header("Origin", origin), 401,
                "emb-pub-exchange-req-invalid.json");
        rr = expect(200, post("/api/v1/embed/" + cidReq + "/exchange", null,
                        "{\"customerToken\":\""
                                + CustomerIdentityToken.sign(reqSecret, cidReq, "u-req", "Req", 300)
                                + "\"}")
                        .header("Authorization", reqEa).header("Origin", origin),
                "emb-pub-exchange-req-customer.json");
        String customerEa = "Embed " + jsonPath(rr, "sessionToken");

        // ── required 渠道的会话票入口规则 ──
        assertGolden(get("/api/v1/embed/" + cidReq + "/config", null)
                .header("Authorization", reqEa).header("Origin", origin), 200,
                "emb-pub-config-req.json");
        assertGolden(post("/api/v1/embed/" + cidReq + "/sessions", null, null)
                .header("Authorization", reqEa).header("Origin", origin), 403,
                "emb-pub-req-kee-nosession.json");
        // L9 frame-policy：普通渠道 200 + CSP 头；渠道不存在 200 无头（fail-open）
        MvcResult fp = mockMvc.perform(get("/api/v1/embed-frame-policy/" + cid, null)).andReturn();
        assertEquals(200, fp.getResponse().getStatus());
        assertEquals("frame-ancestors 'self' https://a.example.com *.b.example.com https://c.example.com",
                fp.getResponse().getHeader("Content-Security-Policy"), "CSP 头应派生自 allowedOrigins");
        assertGolden(get("/api/v1/embed-frame-policy/" + cid, null), 200, "emb-pub-frame-policy.json");
        assertGolden(get("/api/v1/embed-frame-policy/5299999999999999999", null),
                200, "emb-pub-frame-policy-unknown.json");
        // 渠道切到 required 后，存量匿名票立即失效：降回 anonymous 换一张票，再切回 required
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cidReq, owner,
                "{\"authMode\":\"anonymous\",\"allowedOrigins\":[\"https://a.example.com\"]}"),
                200, "emb-mgmt-update-req-anon.json");
        MvcResult legacy = expect(200, post("/api/v1/embed/" + cidReq + "/exchange", null, null)
                .header("Authorization", reqEa).header("Origin", origin), "emb-pub-exchange.json");
        String legacyTicket = jsonPath(legacy, "sessionToken");
        assertGolden(putJson("/api/admin/v1/embed-channels/" + cidReq, owner,
                "{\"authMode\":\"required\",\"allowedOrigins\":[\"https://a.example.com\"]}"),
                200, "emb-mgmt-update-req-required.json");
        assertGolden(post("/api/v1/embed/" + cidReq + "/sessions", null, null)
                .header("Authorization", "Embed " + legacyTicket).header("Origin", origin), 403,
                "emb-pub-req-kee-anon.json");
        // 客户票：建会话正常
        assertGolden(post("/api/v1/embed/" + cidReq + "/sessions", null, null)
                .header("Authorization", customerEa).header("Origin", origin), 201,
                "emb-pub-req-customer-session.json");
    }

    /** 回显指定渠道的 SSO 密钥明文（owner 上下文）。 */
    /** 过滤器直写错误按请求语言渲染（中文头 / 无头默认英文），形态仍是单键 error。 */
    @Test
    void filterErrorsRenderRequestLocale() throws Exception {
        MvcResult zh = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/embed/unknown-channel/config")
                .header("Accept-Language", "zh-CN")).andReturn();
        assertEquals(401, zh.getResponse().getStatus(), raw(zh));
        assertEquals("需要 embed 发布令牌", errorField(zh), raw(zh));

        MvcResult en = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/embed/unknown-channel/config")).andReturn();
        assertEquals(401, en.getResponse().getStatus(), raw(en));
        assertEquals("embed publish token is required", errorField(en), raw(en));
    }

    private static String errorField(MvcResult r) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .path("error").asText();
    }

    // ═══════════════════ 四、客户身份面（viewer / claim；放最后：claim 会改 SES_MAIN 归属） ═══════════════════

    private void customerFace(String cid, String ea, String origin, String ssoSecret,
                              String sigMain) throws Exception {
        // 宿主签名（参考实现同式）→ exchange 绑定客户
        String customerToken = CustomerIdentityToken.sign(ssoSecret, cid, "host-u-1", "Alice", 300);
        MvcResult r = expect(200, post("/api/v1/embed/" + cid + "/exchange", null,
                        "{\"customerToken\":\"" + customerToken + "\"}")
                        .header("Authorization", ea).header("Origin", origin),
                "emb-pub-exchange-customer.json");
        String customerEa = "Embed " + jsonPath(r, "sessionToken");

        // viewer：匿名空串 / 客户带展示名
        assertGolden(get("/api/v1/embed/" + cid + "/viewer", null)
                .header("Authorization", ea).header("Origin", origin), 200,
                "emb-pub-viewer-anonymous.json");
        assertGolden(get("/api/v1/embed/" + cid + "/viewer", null)
                .header("Authorization", customerEa).header("Origin", origin), 200,
                "emb-pub-viewer-customer.json");

        // claim：无访客头 400 → 改归该访客全部历史会话 → 幂等再归 0
        assertGolden(post("/api/v1/embed/" + cid + "/sessions/claim", null, null)
                .header("Authorization", customerEa).header("Origin", origin), 400,
                "emb-pub-claim-badvisitor.json");
        assertGolden(post("/api/v1/embed/" + cid + "/sessions/claim", null, null)
                .header("Authorization", customerEa).header("Origin", origin)
                .header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-claim.json");
        assertGolden(post("/api/v1/embed/" + cid + "/sessions/claim", null, null)
                .header("Authorization", customerEa).header("Origin", origin)
                .header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-claim-again.json");

        // 改归后：旧匿名票失去访问（404，与既有 404 同形）；客户票照常读到同一会话
        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_MAIN + "/load", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A),
                404, "emb-pub-load-404.json");
        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_MAIN + "/load", null)
                .header("Authorization", customerEa).header("Origin", origin)
                .header("X-Embed-Session", sigMain), 200, "emb-pub-load.json");

        // 登录客户上报 message_sent：客户票 + 会话签名即可，不能依赖访客头。
        MvcResult customerEvent = mockMvc.perform(postJson("/api/v1/embed/" + cid + "/sessions/"
                + SES_MAIN + "/events", null,
                "{\"type\":\"message_sent\",\"query\":\"登录后的问题\",\"sessionId\":\"" + SES_MAIN + "\"}")
                .header("Authorization", customerEa).header("Origin", origin)
                .header("X-Embed-Session", sigMain)).andReturn();
        assertEquals(200, customerEvent.getResponse().getStatus(), raw(customerEvent));
        assertEquals("{\"code\":0,\"data\":null,\"message\":\"ok\"}", raw(customerEvent));
    }

    // ═══════════════════ 二、公开面 ═══════════════════

    private void publicFace(String cid, String ptoken, String cidMin, String cidOff,
                            String sigMain) throws Exception {
        String ea = "Embed " + ptoken;
        String origin = "https://a.example.com";

        assertGolden(get("/api/v1/embed/" + cid + "/config", null).header("Origin", origin),
                401, "emb-pub-noauth.json");
        assertGolden(get("/api/v1/embed/" + cid + "/config", null)
                .header("Authorization", "Embed em_wrongtoken").header("Origin", origin),
                401, "emb-pub-badtoken.json");
        assertGolden(get("/api/v1/embed/" + cid + "/config", null)
                .header("Authorization", ea).header("Origin", "https://evil.example"),
                403, "emb-pub-badorigin.json");
        assertGolden(post("/api/v1/embed/" + cidOff + "/exchange", null, null)
                .header("Authorization", "Embed " + ptokenOff)
                .header("Origin", "https://c.example.com"), 403, "emb-pub-disabled.json");
        assertGolden(get("/api/v1/embed/" + cid + "/config", null)
                .header("Authorization", ea).header("Origin", origin), 200, "emb-pub-config.json");

        MvcResult r = expect(200, post("/api/v1/embed/" + cid + "/exchange", null, null)
                .header("Authorization", ea).header("Origin", origin), "emb-pub-exchange.json");
        String stoken = jsonPath(r, "sessionToken");
        assertGolden(post("/api/v1/embed/" + cid + "/exchange", null, null)
                .header("Authorization", "Embed " + stoken).header("Origin", origin), 403,
                "emb-pub-exchange-session-token.json");
        assertGolden(post("/api/v1/embed/" + cid + "/exchange", null, null)
                .header("Authorization", "Bearer " + ptoken).header("Origin", origin), 401,
                "emb-pub-exchange-bearer.json");

        assertGolden(get("/api/v1/embed/" + cidMin + "/suggested-questions", null)
                .header("Authorization", "Embed " + ptokenMin).header("Origin", origin), 200,
                "emb-pub-suggested-off.json");
        assertGolden(get("/api/v1/embed/" + cid + "/suggested-questions", null)
                .header("Authorization", ea).header("Origin", origin), 200, "emb-pub-suggested.json");
        assertGolden(get("/api/v1/embed/" + cid + "/suggested-questions", null)
                .param("limit", "99").header("Authorization", ea).header("Origin", origin), 200,
                "emb-pub-suggested-limit.json");

        assertGolden(get("/api/v1/embed/" + cid + "/chunks/5249999999999999901",
                null).header("Authorization", ea).header("Origin", origin), 404, "emb-pub-chunk-404.json");
        assertGolden(get("/api/v1/embed/" + cid + "/chunks/" + CH_A, null)
                .header("Authorization", ea).header("Origin", origin), 200, "emb-pub-chunk-ok.json");
        assertGolden(get("/api/v1/embed/" + cid + "/chunks/" + CH_B, null)
                .header("Authorization", ea).header("Origin", origin), 403, "emb-pub-chunk-forbidden.json");
        assertGolden(get("/api/v1/embed/" + cid + "/chunks/" + CH_F, null)
                .header("Authorization", ea).header("Origin", origin), 403,
                "emb-pub-chunk-cross-tenant.json");

        assertGolden(post("/api/v1/embed/" + cid + "/sessions", null, null)
                .header("Authorization", ea).header("Origin", origin), 201, "emb-pub-create-session.json");

        // 历史会话场景数据：A2（有消息、更晚）+ EMPTY（无消息）+ VB（别的访客、有消息）
        jdbc.update("INSERT INTO sessions (id, tenant_id, title, description, user_id, "
                + "embed_visitor_id, created_at, updated_at) VALUES "
                + "(?, 10006, '订单问题', ?, ?, ?, '2026-09-02 09:00:00+00', '2026-09-02 09:00:00+00'), "
                + "(?, 10006, '', ?, ?, NULL, '2026-09-02 09:00:00+00', '2026-09-02 09:00:00+00'), "
                + "(?, 10006, '', ?, ?, ?, '2026-09-03 09:00:00+00', '2026-09-03 09:00:00+00')",
                SES_A2, "embed_channel:" + cid, "embed_session:10006:" + cid + ":" + SES_A2, VISITOR_A,
                SES_EMPTY, "embed_channel:" + cid, "embed_session:10006:" + cid + ":" + SES_EMPTY,
                SES_VB, "embed_channel:" + cid, "embed_session:10006:" + cid + ":" + SES_VB, VISITOR_B);
        jdbc.update("INSERT INTO messages (id, request_id, session_id, tenant_id, role, content, is_completed, "
                + "agent_duration_ms, channel, rendered_content, agent_id, agent_tenant_id, model_id, "
                + "execution_context, knowledge_references, mentioned_items, images, attachments, "
                + "artifacts, created_at, updated_at) VALUES "
                + "(?, 'b6f00000-0000-0000-0000-000000000602', ?, 10006, 'user', '我要查订单', TRUE, 0, "
                + "'', '', '', 0, NULL, '{}', '[]', '[]', '[]', '[]', '[]', "
                + "'2026-09-02 09:00:00+00', '2026-09-02 09:00:00+00'), "
                + "(?, 'b6f00000-0000-0000-0000-000000000603', ?, 10006, 'assistant', '订单在运送中', TRUE, 0, "
                + "'', '', '', 0, NULL, '{}', '[]', '[]', '[]', '[]', '[]', "
                + "'2026-09-03 09:00:00+00', '2026-09-03 09:00:00+00')",
                MSG_A2, SES_A2, MSG_VB, SES_VB);

        // 历史会话列表：只含本渠道 + 本访客 + 有消息；A2 更晚 ⇒ 排在 MAIN 前；EMPTY 不出现
        assertGolden(get("/api/v1/embed/" + cid + "/sessions", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-sessions-list.json");
        assertGolden(get("/api/v1/embed/" + cid + "/sessions", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Visitor", VISITOR_B), 200, "emb-pub-sessions-list-visitor-b.json");
        assertGolden(get("/api/v1/embed/" + cid + "/sessions", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Visitor", "visitor-c-empty"), 200, "emb-pub-sessions-list-empty.json");
        assertGolden(get("/api/v1/embed/" + cid + "/sessions", null)
                .header("Authorization", ea).header("Origin", origin), 400,
                "emb-pub-sessions-list-novisitor.json");

        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_MAIN + "/load", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-load.json");
        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_MAIN + "/load", null)
                .header("Authorization", ea).header("Origin", origin), 403, "emb-pub-load-nosig.json");
        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_MAIN + "/load", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", "bogus"), 403, "emb-pub-load-badsig.json");
        assertGolden(get("/api/v1/embed/" + cid + "/messages/" + SES_OTHER + "/load", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigOther), 403, "emb-pub-load-othersession.json");
        assertGolden(get("/api/v1/embed/" + cid + "/messages/5259999999999999999/load",
                null).header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", "x"), 404, "emb-pub-load-404.json");
        // （emb-pub-load-badvisitor：容器层畸形头拒绝，MockMvc 不重放，A/B 验证）

        // 停止已结束的消息：委托会话域 ⇒ 200 + 统一外壳（200 + 统一外壳）
        MvcResult stopped = mockMvc.perform(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN
                + "/stop", null, "{\"messageId\":\"" + MSG_DONE + "\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A)).andReturn();
        assertEquals(200, stopped.getResponse().getStatus(), raw(stopped));   // 委托 session ⇒ 200 + 外壳
        assertEquals("{\"code\":0,\"data\":null,\"message\":\"ok\"}", raw(stopped), "外壳恒存在（200 + 统一外壳）");
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/stop", null,
                "{\"messageId\":\"5269999999999999991\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 404, "emb-pub-stop-404.json");
        assertGolden(post("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/stop", null, null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-stop-nobody.json");

        assertGolden(get("/api/v1/embed/" + cidMin + "/sessions/" + SES_OTHER + "/messages/"
                + MSG_DONE + "/suggestions", null)
                .header("Authorization", "Embed " + ptokenMin).header("Origin", origin)
                .header("X-Embed-Session", sigOther), 200, "emb-pub-suggestions-off.json");
        assertGolden(get("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/messages/"
                + "5269999999999999999/suggestions", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 404, "emb-pub-suggestions-get-none.json");
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/messages/"
                + MSG_DONE + "/suggestions", null, "not-json")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-suggestions-ensure-badbody.json");

        // 种推荐问题集（对照脚本 SQL）
        jdbc.update("INSERT INTO message_suggestion_sets (id, tenant_id, session_id, "
                + "assistant_message_id, agent_id, agent_tenant_id, placement, config_hash, locale, "
                + "status, allow_regenerate, suppression_reason, questions, model_id, prompt_tokens, "
                + "completion_tokens, latency_ms, error_code, created_at, updated_at) VALUES "
                + "(?, 10006, ?, ?, ?, 10006, 'after_answer', 'no-agent-config', 'zh-CN', 'ready', "
                + "TRUE, '', '[{\"id\":\"q1\",\"question\":\"还想了解什么？\"}]', NULL, 0, 0, 0, '', "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                SSET, SES_MAIN, MSG_DONE, AG);

        assertGolden(get("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/messages/"
                + MSG_DONE + "/suggestions", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-suggestions-get.json");
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/suggestion-events",
                null, "{\"suggestionSetId\":\"" + SSET + "\",\"questionId\":\"q1\","
                        + "\"eventType\":\"impression\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-suggestion-events.json");   // 委托 session ⇒ 200 + 外壳
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/suggestion-events",
                null, "not-json")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-suggestion-events-badbody.json");

        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/events", null,
                "{\"type\":\"message_deleted\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-events-badtype.json");
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/events", null,
                "not-json")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-events-badbody.json");
        MvcResult evented = mockMvc.perform(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN
                + "/events", null, "{\"type\":\"message_sent\",\"query\":\"你好\",\"content\":\"收到\","
                        + "\"sessionId\":\"\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A)).andReturn();
        assertEquals(200, evented.getResponse().getStatus(), raw(evented));
        assertEquals("{\"code\":0,\"data\":null,\"message\":\"ok\"}", raw(evented), "事件受理回执必须无响应体");   // 该路由自行构造 204 空体（未迁移 ✓）

        String svcOauth = "5280000000000000601";
        assertGolden(post("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/mcp-services/"
                + svcOauth + "/oauth/authorize-url", null, null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 400, "emb-pub-mcp-authorize-nobody.json");
        assertGolden(postJson("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/mcp-services/"
                + svcOauth + "/oauth/authorize-url", null,
                "{\"redirectUri\":\"https://a.example.com/oauth\",\"frontendRedirect\":\"\"}")
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 404, "emb-pub-mcp-authorize-unknown.json");
        assertGolden(get("/api/v1/embed/" + cid + "/sessions/" + SES_MAIN + "/mcp-services/"
                + svcOauth + "/oauth/status", null)
                .header("Authorization", ea).header("Origin", origin)
                .header("X-Embed-Session", sigMain).header("X-Embed-Visitor", VISITOR_A), 200, "emb-pub-mcp-status.json");
    }

    /**
     * 回归：历史匿名渠道切到「可升级/必须登录」时必须自动补 SSO 密钥。
     * 之前 update 只做 requireEnabledSecret → 保存 400；管理面又没有先于保存的生成入口。
     */
    @Test
    void anonymousChannelSwitchingToIdentityModeProvisionsSsoSecret() throws Exception {
        MvcResult created = mockMvc.perform(postJson("/api/admin/v1/agents/" + AG + "/embed-channels",
                owner, "{\"name\":\"sso-auto\",\"allowedOrigins\":[\"https://a.example.com\"],"
                        + "\"authMode\":\"anonymous\"}")).andReturn();
        assertEquals(201, created.getResponse().getStatus(), raw(created));
        String cid = jsonPath(created, "id");

        MvcResult updated = mockMvc.perform(putJson("/api/admin/v1/embed-channels/" + cid, owner,
                "{\"authMode\":\"upgradeable\",\"allowedOrigins\":[\"https://a.example.com\"]}"))
                .andReturn();
        assertEquals(200, updated.getResponse().getStatus(), raw(updated));
        assertEquals("upgradeable", jsonPath(updated, "authMode"));
        assertEquals(true, Boolean.parseBoolean(jsonPath(updated, "hasSsoSecret")), raw(updated));

        MvcResult reveal = mockMvc.perform(post("/api/admin/v1/embed-channels/" + cid
                + "/reveal-sso-secret", owner, "{}")).andReturn();
        assertEquals(200, reveal.getResponse().getStatus(), raw(reveal));
        assertTrue(jsonPath(reveal, "ssoSecret").startsWith("es_"), raw(reveal));
    }

    // create-disabled / create-minimal 的 token（公开面 disabled/交换链要用）
    private String ptokenOff = "";
    private String ptokenMin = "";
    private String sigOther = "";

    // ═══════════════════ 基建 ═══════════════════

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/admin/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), raw(result));
        Matcher m = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(raw(result));
        assertTrue(m.find(), "login 响应应含 token: " + raw(result));
        return m.group(1);
    }

    /** 对照脚本 sig()：HMAC-SHA256(token, "cid|sid") base64url 无填充。 */
    private static String sig(String publishToken, String channelId, String sessionId) {
        EmbedChannelEntity tmp = new EmbedChannelEntity();
        tmp.setId(Long.valueOf(channelId));
        tmp.setPublishToken(publishToken);
        return EmbedTokens.signHandle(tmp, sessionId);
    }

    private void assertGolden(MockHttpServletRequestBuilder req, int status, String goldenName)
            throws Exception {
        expect(status, req, goldenName);
    }

    private MvcResult expect(int status, MockHttpServletRequestBuilder req, String goldenName)
            throws Exception {
        MvcResult r = mockMvc.perform(req).andReturn();
        assertEquals(status, r.getResponse().getStatus(), goldenName + " 状态码不符: " + raw(r));
        GoldenContract.check(goldenName, EmbedContractTest::mask, raw(r));
        return r;
    }

    private static MockHttpServletRequestBuilder get(String url, String bearer) {
        MockHttpServletRequestBuilder b = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url);
        return bearer == null ? b : b.header("Authorization", bearer);
    }

    private static MockHttpServletRequestBuilder post(String url, String bearer, String body) {
        MockHttpServletRequestBuilder b = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url);
        if (bearer != null) {
            b = b.header("Authorization", bearer);
        }
        if (body != null) {
            b = b.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return b;
    }

    private static MockHttpServletRequestBuilder postJson(String url, String bearer, String body) {
        MockHttpServletRequestBuilder b = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post(url).contentType(MediaType.APPLICATION_JSON);
        if (bearer != null) {
            b = b.header("Authorization", bearer);
        }
        return body == null ? b : b.content(body);
    }

    private static MockHttpServletRequestBuilder putJson(String url, String bearer, String body) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put(url).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder delete(String url, String bearer) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete(url).header("Authorization", bearer);
    }

    private static String mask(String s) {
        // 先长前缀：会话票 ems_ 必须先于发布票 em_ 掩码，否则随机票面若含 "em_"
        // 会被发布票规则截断，留下不足 20 位的半截会话票（偶发假红）。
        s = SESSION_TOKEN_PATTERN.matcher(s).replaceAll("ems_<token>");
        s = PUBLISH_TOKEN_PATTERN.matcher(s).replaceAll("em_<token>");
        s = SSO_SECRET_PATTERN.matcher(s).replaceAll("es_<secret>");
        s = SIG_PATTERN.matcher(s).replaceAll("$1<sig>\"");
        s = TS_PATTERN.matcher(s).replaceAll("<ts>");
        s = UUID_PATTERN.matcher(s).replaceAll("\"<uuid>\"");
        return NUMERIC_ID_PATTERN.matcher(s).replaceAll("\"<uuid>\"");
    }

    private static String jsonPath(MvcResult r, String path) throws Exception {
        com.fasterxml.jackson.databind.JsonNode node =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw(r));
                // 统一外壳下先下钻 data
                if (node.isObject() && node.has("code") && node.has("data")) { node = node.get("data"); }
        for (String seg : path.split("\\.")) {
            if (node.isArray() && seg.matches("\\d+")) {
                node = node.get(Integer.parseInt(seg));
            } else {
                node = node.get(seg);
            }
        }
        return node.asText();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper RAW_SEMANTIC_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static String raw(MvcResult r) throws Exception {
        // 语义比较：与 golden 同侧归一（非 JSON 文本原样）
        return ContractJson.semantic(RAW_SEMANTIC_MAPPER,
                r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }


}
