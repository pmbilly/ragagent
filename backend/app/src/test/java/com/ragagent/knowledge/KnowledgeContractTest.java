package com.ragagent.knowledge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 契约测试：KB CRUD + 文档 CRUD，对照 golden 逐字节比对。
 *
 * golden 录制序：probe-kb → golden-kb(录) → list(录) → get(录) → 404(录) → {}(不录)
 * → update(录) → pin(录) → move-targets(录)；文档序：upload(录) → list/get(结构断言，
 * 处理状态异步竞态) → 404(录) → manual(录) → folders(录) → bad-status(录) → update(录) → delete(录)。
 * 掩码：UUID、时间戳、knowledge_base_id、file_path、task_id。
 */
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeContractTest {

    private static final String BCRYPT = "$2a$10$9U3ZmqQkmCqoQUZapJ1Txe5puo70IHlrnyZnSdE9LO/HUagt5exnK"; // Passw0rd!
    private static final OffsetDateTime TS = OffsetDateTime.of(2026, 9, 17, 10, 0, 0, 123456000, ZoneOffset.ofHours(8));
    private static final String STORAGE_BACKEND_ID = "7220412554";
    /** 隐藏库（is_temporary=true）的行 id——模拟 __chat_history__。 */
    private static final long TEMPORARY_KB_ID = 1701832535L;
    private static final byte[] DOC_BYTES = "hello world phase3 golden document\n".getBytes(StandardCharsets.UTF_8);

    private static final Pattern TS_PATTERN = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})");
    private static final Pattern UUID_KEY_PATTERN = Pattern.compile(
            "\"(id|knowledge_base_id|knowledgeBaseId|task_id|taskId)\":\"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\"");
    /** bigint 迁移后主键是十进制串；与 UUID 旧金片同样的 <id> 掩码语义。 */
    private static final Pattern NUMERIC_ID_KEY_PATTERN = Pattern.compile(
            "\"(id|knowledge_base_id|knowledgeBaseId|task_id|taskId)\":\"[0-9]+\"");
    private static final Pattern FILE_PATH_PATTERN = Pattern.compile("\"(?:file_path|filePath)\":\"[^\"]*\"");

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

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);

        Tenant tenant = new Tenant();
        tenant.setId(10002L);
        tenant.setName("phase1-test-tenant");
        tenant.setStatus("active");
        tenant.setDefaultStorageBackendId(STORAGE_BACKEND_ID);
        tenantMapper.insert(tenant);

        // 单一持久面（本刀删除知识域重复 mapper）：种子改走测试自带的 jdbc。
        // 只插旧 mapper 时代显式设置过的 4 列，其余列（config/status/...）由 schema 默认值填充
        // ——与 MyBatis-Plus "跳过 null 字段" 的旧行为逐字一致。
        jdbc.update("INSERT INTO storage_backends (id, tenant_id, name, provider) VALUES (?, ?, ?, ?)",
                STORAGE_BACKEND_ID, 10002L, "local-default", "local");

        insertUser("5454095938", "phase1test", "java-phase1@ragagent.test");
        insertUser("6829721613", "phase1viewer", "java-phase1-viewer@ragagent.test");
        insertMember("5454095938", "owner");
        insertMember("6829721613", "viewer");
    }

    private void insertUser(String id, String username, String email) {
        User user = new User();
        user.setId(Long.valueOf(id));
        user.setUsername(username);
        user.setEmail(email);
        user.setPasswordHash(BCRYPT);
        user.setTenantId(10002L);
        user.setIsActive(true);
        user.setPreferences(new UserPreferences());
        user.setCreatedAt(TS);
        user.setUpdatedAt(TS);
        userMapper.insert(user);
    }

    private void insertMember(String userId, String role) {
        TenantMember member = new TenantMember();
        member.setUserId(Long.valueOf(userId));
        member.setTenantId(10002L);
        member.setRole(role);
        member.setStatus("active");
        member.setJoinedAt(TS);
        memberMapper.insert(member);
    }

    // ── KB CRUD（按录制序） ────────────────────────────────────────────────

    @Test
    void kbCrudLifecycle() throws Exception {
        String token = login("java-phase1@ragagent.test");

        // 1. probe-kb（无 golden，作为 list/move-targets 的确定性地基）
        mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"probe-kb\"}"))
                .andExpect(status().isCreated());

        // 2. golden-kb → 201 掩码比对
        MvcResult created = mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"golden-kb\",\"description\":\"phase3 golden\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        GoldenContract.check("kb-create.json", KnowledgeContractTest::mask, created.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String kbId = extractUuid(created.getResponse().getContentAsString(StandardCharsets.UTF_8), "\"id\":\"");

        // 3. list → 掩码比对（probe-kb + golden-kb，插入序）
        MvcResult list = mockMvc.perform(get("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("kb-list.json", KnowledgeContractTest::mask, list.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // 4. get → 掩码比对
        MvcResult got = mockMvc.perform(get("/api/admin/v1/knowledge-bases/" + kbId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("kb-get.json", KnowledgeContractTest::mask, got.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // 5. 404 → 静态 golden
        MvcResult gb1 = mockMvc.perform(get("/api/admin/v1/knowledge-bases/999999999")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
            .andReturn();
        assertGolden(gb1, "kb-not-found.json");

        // 6. {} 空名 KB（不录 golden，作为 move-targets 第三行）
        mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isCreated());

        // 7. update → 掩码比对
        MvcResult updated = mockMvc.perform(put("/api/admin/v1/knowledge-bases/" + kbId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"id\":\"" + kbId + "\",\"name\":\"golden-kb-renamed\",\"description\":\"updated desc\"}"))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("kb-update.json", KnowledgeContractTest::mask, updated.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // 8. pin → 掩码比对
        MvcResult pinned = mockMvc.perform(put("/api/admin/v1/knowledge-bases/" + kbId + "/pin")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("kb-pin.json", KnowledgeContractTest::mask, pinned.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // 9. move-targets → 掩码比对（probe-kb + 空名 KB，原始实体序列化）
        MvcResult targets = mockMvc.perform(get("/api/admin/v1/knowledge-bases/" + kbId + "/move-targets")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("kb-move-targets.json", KnowledgeContractTest::mask, targets.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void kbCreateForbiddenForViewer() throws Exception {
        String token = login("java-phase1-viewer@ragagent.test");
        MvcResult gb2 = mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"v-kb\"}"))
                .andExpect(status().isForbidden())
            .andReturn();
        assertGolden(gb2, "kb-create-forbidden-viewer.json");
    }

    // ── 文档 CRUD ─────────────────────────────────────────────────────────

    @Test
    void knowledgeLifecycle() throws Exception {
        String token = login("java-phase1@ragagent.test");
        // 建 KB（无存储后端的解析差异：种子已含默认后端）
        MvcResult kb = mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"golden-kb\",\"description\":\"phase3 golden\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String kbId = extractUuid(kb.getResponse().getContentAsString(StandardCharsets.UTF_8), "\"id\":\"");

        // 1. 上传文件 → 掩码比对（file_hash 静态：内容字节与录制一致）
        MockMultipartFile file = new MockMultipartFile(
                "file", "golden-doc.txt", "text/plain", DOC_BYTES);
        MvcResult uploaded = mockMvc.perform(multipart("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge/file")
                        .file(file)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated())
                .andReturn();
        GoldenContract.check("doc-upload-file.json", KnowledgeContractTest::mask, uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String docId = extractUuid(uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8), "\"id\":\"");

        // 1b. 重复上传同一内容 → 409 统一错误体（code=1001010204，details 带已存在文档 ID）
        MvcResult dup = mockMvc.perform(multipart("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge/file")
                        .file(new MockMultipartFile("file", "golden-doc.txt", "text/plain", DOC_BYTES))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andReturn();
        String dupBody = dup.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(dupBody.contains("\"code\":1001010204"), "重复文档错误码应为 1001010204: " + dupBody);
        assertTrue(dupBody.contains("\"message\":\"file already exists (same content)\""),
                "重复文档文案（无语言头 → en-US）: " + dupBody);
        assertTrue(dupBody.contains(docId), "details 应带已存在文档 ID: " + dupBody);
        assertTrue(dupBody.startsWith("{\"code\":1001010204"), "统一错误体应含 code:1001010204: " + dupBody);

        // 2. list/get：结构断言（处理状态由异步 worker 竞态决定）
        MvcResult list = mockMvc.perform(get("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge")
                        .header("Authorization", "Bearer " + token)
                        .param("page", "1")
                        .param("page_size", "20"))
                .andExpect(status().isOk())
                .andReturn();
        String listBody = list.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(listBody.contains("\"total\":1") && listBody.contains("golden-doc.txt"), "list 应含 1 篇文档: " + listBody);

        MvcResult got = mockMvc.perform(get("/api/admin/v1/knowledge/" + docId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String gotBody = got.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(gotBody.contains("\"title\":\"golden-doc.txt\""), "get 应返回该文档: " + gotBody);

        // 3. 404 → 静态 golden
        MvcResult gb3 = mockMvc.perform(get("/api/admin/v1/knowledge/999999999")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
            .andReturn();
        assertGolden(gb3, "doc-not-found.json");

        // 4. folders → 静态 golden（录制时仅上传文档 1 篇；只排除 deleting，draft 计入）
        MvcResult gb4 = mockMvc.perform(get("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge/folders")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
            .andReturn();
        assertGolden(gb4, "doc-folders.json");

        // 5. manual draft → 掩码比对
        MvcResult manual = mockMvc.perform(post("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge/manual")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"title\":\"golden-manual\",\"content\":\"# Golden Manual\\n\\nhello manual knowledge\",\"status\":\"draft\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        GoldenContract.check("doc-manual-create.json", KnowledgeContractTest::mask, manual.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String manualId = extractUuid(manual.getResponse().getContentAsString(StandardCharsets.UTF_8), "\"id\":\"");

        // 6. manual 非法 status → 静态 golden（400）
        MvcResult gb5 = mockMvc.perform(post("/api/admin/v1/knowledge-bases/" + kbId + "/knowledge/manual")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"title\":\"x\",\"content\":\"y\",\"status\":\"enabled\"}"))
                .andExpect(status().isBadRequest())
            .andReturn();
        assertGolden(gb5, "doc-manual-bad-status.json");

        // 7. update → 掩码比对
        MvcResult updated = mockMvc.perform(put("/api/admin/v1/knowledge/" + manualId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"title\":\"golden-manual-renamed\",\"description\":\"updated\"}"))
                .andExpect(status().isOk())
                .andReturn();
        GoldenContract.check("doc-update.json", KnowledgeContractTest::mask, updated.getResponse().getContentAsString(StandardCharsets.UTF_8));

        // 8. delete → 202 异步受理 + 掩码比对（taskId 动态）
        MvcResult deleted = mockMvc.perform(delete("/api/admin/v1/knowledge/" + manualId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andReturn();
        GoldenContract.check("doc-delete.json", KnowledgeContractTest::mask, deleted.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    // ── 隐藏库过滤 ─────────────────────────────────────────────────────────

    /**
     * 列表必须排除系统托管/隐藏库（{@code is_temporary = true}）。
     *
     * <p>实案：「聊天历史」自动开通的 {@code __chat_history__} 曾因缺失 hidden-KB 过滤
     * 出现在知识库列表里（见 {@code KnowledgeBaseQueryService.listKnowledgeBases}
     * 的 javadoc）。这里直接落一行隐藏库，断言列表不含它、且普通库照常出现。</p>
     */
    @Test
    void listKnowledgeBasesExcludesTemporary() throws Exception {
        String token = login("java-phase1@ragagent.test");

        MvcResult visible = mockMvc.perform(post("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"visible-kb\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String visibleId = extractUuid(
                visible.getResponse().getContentAsString(StandardCharsets.UTF_8), "\"id\":\"");

        // 生产路径只有 provisionChatHistoryKnowledgeBase 会建隐藏库，测试直接落一行。
        jdbc.update("INSERT INTO knowledge_bases"
                        + " (id, name, tenant_id, type, is_temporary, description, creator_id)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                TEMPORARY_KB_ID, "__chat_history__", 10002L, "document", true,
                "Auto-managed knowledge base for chat history message indexing",
                5454095938L);

        MvcResult list = mockMvc.perform(get("/api/admin/v1/knowledge-bases")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String body = list.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains(visibleId), "普通库应出现在列表里: " + body);
        assertFalse(body.contains(String.valueOf(TEMPORARY_KB_ID)),
                "隐藏库（is_temporary=true）不得出现在列表里: " + body);
    }

    // ── 工具 ─────────────────────────────────────────────────────────────

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/admin/v1/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        java.util.regex.Matcher m = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(body);
        assertTrue(m.find(), "login 响应应含 token: " + body);
        return m.group(1);
    }




    private static String extractUuid(String body, String keyPrefix) {
        java.util.regex.Matcher m = Pattern.compile(
                java.util.regex.Pattern.quote(keyPrefix) + "([0-9]+)").matcher(body);
        assertTrue(m.find(), "响应应含 UUID (" + keyPrefix + "): " + body);
        return m.group(1);
    }

    /** 与 golden 比对前的统一掩码 */
    // ── 金片对比（语义归一 + strip + -Dcontract.refresh 重录） ──

    private static void assertGolden(org.springframework.test.web.servlet.MvcResult r,
            String name) throws Exception {
        GoldenContract.assertEquals("src/test/resources/contracts",
                name, KnowledgeContractTest::mask,
                r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String mask(String s) {
        // 语义比较入口：键序/转义归一后再掩码
        s = ContractJson.semantic(s);
        String out = UUID_KEY_PATTERN.matcher(s).replaceAll("\"$1\":\"<id>\"");
        out = NUMERIC_ID_KEY_PATTERN.matcher(out).replaceAll("\"$1\":\"<id>\"");
        out = TS_PATTERN.matcher(out).replaceAll("<ts>");
        out = FILE_PATH_PATTERN.matcher(out).replaceAll("\"filePath\":\"<path>\"");
        return out;
    }
}
