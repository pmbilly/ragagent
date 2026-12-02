package com.ragagent.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.TestSchema;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.chunk.ChunkRevisionConflictException;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.ChunkRevision;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseIndexingStrategy;
import com.ragagent.knowledge.mapper.ChunkMapper;
import com.ragagent.knowledge.mapper.ChunkRevisionMapper;
import com.ragagent.knowledge.mapper.KnowledgeBaseMapper;
import com.ragagent.knowledge.mapper.KnowledgeMapper;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.service.chunk.ChunkEditService;
import com.ragagent.model.domain.Model;
import com.ragagent.model.mapper.ModelMapper;
import com.ragagent.modelruntime.api.ModelParameters;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * chunk 编辑链路语义（H2）：乐观锁冲突（409 面）、校验的 500 面文案、source_content
 * 惰性回填、revision 快照记"上一个 editor"、writableChunk 四类错误 + moving 409、
 * 删除走守卫、rebuildParentContent 倒序替换与冲突追加、图片子块停用联动、
 * syncChunkIndex 执行体（策略关 → return；策略开+模型在 → 真实出站失败标 failed）。
 * {@code @AutoConfigureMockMvc} 仅为共享 Spring 上下文缓存键（见 ChunkRepositoryTest 类注释）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ChunkEditServiceTest {

    private static final long TENANT = 10002L;
    private static final long KB = 901L;
    private static final long DOC = 1001L;
    private static final long MOVING_DOC = 1002L;
    private static final long ACTOR = 5001L;
    private static final long PREV_EDITOR = 6001L;
    private static final long OLD_EDITOR = 6002L;
    private static final ObjectMapper M = new ObjectMapper();
    private static final OffsetDateTime PAST = OffsetDateTime.parse("2020-01-01T00:00:00Z");
    private static final OffsetDateTime OLDER = OffsetDateTime.parse("2021-01-01T00:00:00Z");
    private static final OffsetDateTime NEWER = OffsetDateTime.parse("2022-01-01T00:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ChunkMapper chunkMapper;
    @Autowired
    private ChunkRevisionMapper revisionMapper;
    @Autowired
    private KnowledgeMapper knowledgeMapper;
    @Autowired
    private KnowledgeBaseMapper kbMapper;
    @Autowired
    private ModelMapper modelMapper;
    @Autowired
    private ChunkRepository repo;
    @Autowired
    private ChunkEditService service;
    @Autowired
    private SsrfGuard ssrfGuard;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("5001"), "owner", false, "5001", false);
        // 2026-09-25 接线批：deleteGeneratedQuestion 经 ModelRuntimeAssembler.getEmbeddingModel
        // 建真实 embedder——构造期做 base URL SSRF 校验，桩 URL（127.0.0.1:1）需注白名单
        whitelistSnapshot = SsrfGuard.snapshotWhitelist();
        ssrfGuard.reloadWhitelist("127.0.0.1,::1,localhost");
    }

    private SsrfGuard.Whitelist whitelistSnapshot;

    @AfterEach
    void cleanup() {
        SsrfGuard.restoreWhitelist(whitelistSnapshot);
        TenantContext.clear();
    }

    // ── 播种辅助 ───────────────────────────────────────────────────────────

    private KnowledgeBase kb(long id, boolean vectorEnabled) {
        KnowledgeBase k = new KnowledgeBase();
        k.setId(id);
        k.setName("kb " + id);
        k.setTenantId(TENANT);
        k.setType("document");
        KnowledgeBaseIndexingStrategy s = new KnowledgeBaseIndexingStrategy();
        s.setVectorEnabled(vectorEnabled);
        s.setKeywordEnabled(vectorEnabled);
        k.setIndexingStrategy(s);
        kbMapper.insert(k);
        return k;
    }

    private Knowledge knowledge(long id, long kbId) {
        return knowledge(id, kbId, null);
    }

    private Knowledge knowledge(long id, long kbId, JsonNode metadata) {
        Knowledge k = new Knowledge();
        k.setId(id);
        k.setTenantId(TENANT);
        k.setKnowledgeBaseId(kbId);
        k.setType("file");
        k.setTitle("doc " + id);
        k.setUpdatedAt(PAST);
        k.setMetadata(metadata);
        knowledgeMapper.insert(k);
        return k;
    }

    private Chunk chunk(long knowledgeId, String content) {
        return chunk(knowledgeId, content, "text");
    }

    private Chunk chunk(long knowledgeId, String content, String type) {
        Chunk c = new Chunk();
        c.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        c.setTenantId(TENANT);
        c.setKnowledgeId(knowledgeId);
        c.setKnowledgeBaseId(KB);
        c.setContent(content);
        c.setChunkIndex(0);
        c.setChunkType(type);
        c.setUpdatedAt(PAST);
        chunkMapper.insert(c);
        return c;
    }

    private Model model(Long id) {
        Model m = new Model();
        m.setId(id);
        m.setCode("model-" + id);
        m.setTenantId(TENANT);
        m.setName("model " + id);
        m.setType("embedding");
        m.setSource("remote");
        m.setStatus("active");
        // 2026-09-22 接线后 syncChunkIndex / regenerateChunkQuestions 会真实出站：
        // baseUrl 指向 127.0.0.1:1 的不可达端口，让出站快速确定性地失败（测试禁真实网络）。
        ModelParameters p = new ModelParameters();
        p.setBaseUrl("http://127.0.0.1:1/v1");
        m.setParameters(p);
        modelMapper.insert(m);
        return m;
    }

    private void setParent(Chunk child, Chunk parent) {
        jdbc.update("UPDATE chunks SET parent_chunk_id = ? WHERE id = ?", parent.getId(), child.getId());
        child.setParentChunkId(parent.getId());
    }

    private JsonNode json(String s) {
        try {
            return M.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String indexStatus(long chunkId) {
        return jdbc.queryForObject("SELECT index_status FROM chunks WHERE id = ?", String.class, chunkId);
    }

    private String sourceContent(long chunkId) {
        return jdbc.queryForObject("SELECT source_content FROM chunks WHERE id = ?", String.class, chunkId);
    }

    // ── UpdateDocumentChunk 成功全链 ───────────────────────────────────────
    // ── UpdateDocumentChunk 成功全链 ───────────────────────────────────────

    @Test
    void updateDocumentChunkFullChainBumpsRevisionSnapshotsAndBackfillsSourceContent() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "old body");
        jdbc.update("UPDATE chunks SET last_editor_id = ? WHERE id = ?", PREV_EDITOR, c.getId());

        Chunk out = service.updateDocumentChunk(IdCodec.format(c.getId()), "  new body  ", null, null);

        // 返回体（内存对象）：trim 过的内容、revision+1、ready、editor 换人
        assertThat(out.getContent()).isEqualTo("new body");
        assertThat(out.getContentRevision()).isEqualTo(1);
        assertThat(out.getIndexStatus()).isEqualTo("ready");
        assertThat(out.getLastEditorId()).isEqualTo(ACTOR);

        // 落库：source_content 惰性回填为编辑前正文；index_status=ready
        assertThat(repo.getChunkById(c.getId()).getContent()).isEqualTo("new body");
        assertThat(sourceContent(c.getId())).isEqualTo("old body");
        assertThat(indexStatus(c.getId())).isEqualTo("ready");

        // 快照：记旧内容与"上一个 editor"（不是本次 actor）
        List<ChunkRevision> revisions = repo.listChunkRevisions(c.getId());
        assertThat(revisions).hasSize(1);
        ChunkRevision snap = revisions.get(0);
        assertThat(snap.getRevision()).isEqualTo(0);
        assertThat(snap.getContent()).isEqualTo("old body");
        assertThat(snap.getEditorId()).isEqualTo(PREV_EDITOR);
        assertThat(snap.getEditSource()).isEqualTo("user");
        assertThat(snap.isEnabled()).isTrue();
        assertThat(snap.getEditedAt()).isEqualTo(PAST);
    }

    @Test
    void updateDocumentChunkNoChangeRetriesFailedIndexBackToReady() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "same body");
        jdbc.update("UPDATE chunks SET index_status = 'failed' WHERE id = ?", c.getId());

        Chunk out = service.updateDocumentChunk(IdCodec.format(c.getId()), "same body", null, null);

        // 无变化但卡在 failed：processing → syncChunkIndex（策略关，直接过）→ ready
        assertThat(out.getIndexStatus()).isEqualTo("ready");
        assertThat(indexStatus(c.getId())).isEqualTo("ready");
        // revision 不动、快照不产生
        assertThat(repo.getChunkById(c.getId()).getContentRevision()).isZero();
        assertThat(repo.listChunkRevisions(c.getId())).isEmpty();
    }

    @Test
    void updateDocumentChunkConflictOnStaleExpectedRevision() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");

        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(c.getId()), "new", null, 5))
                .isInstanceOf(ChunkRevisionConflictException.class);

        // 库未动
        assertThat(repo.getChunkById(c.getId()).getContent()).isEqualTo("body");
        assertThat(repo.listChunkRevisions(c.getId())).isEmpty();
    }

    @Test
    void updateDocumentChunkRejectsEmptyAndOversizedAndNonText() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");
        Chunk image = chunk(DOC, "ocr text", "image_ocr");

        // 纯空白 → chunk content cannot be empty（500 面，业务码直接对外）
        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(c.getId()), "   \n\t ", null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(500);
                    assertThat(e.appError().code()).isEqualTo(1001010191);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_CONTENT_EMPTY.code());
                });
        // 超过 200000 字节（UTF-8 字节计）
        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(c.getId()), "x".repeat(200001), null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_CONTENT_TOO_LONG.code());
                });
        // 恰好 200000 字节可以通过（边界）
        Chunk ok = service.updateDocumentChunk(IdCodec.format(c.getId()), "y".repeat(200000), null, null);
        assertThat(ok.getContent()).hasSize(200000);
        // 非 text 块
        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(image.getId()), "new", null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_NOT_EDITABLE.code());
                });
    }

    // ── 图片校验与图片子块联动 ─────────────────────────────────────────────

    @Test
    void updateDocumentChunkRejectsAddingNewImagesButKeepsExisting() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk plain = chunk(DOC, "body");
        // 新增 Markdown 图 → 拒绝
        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(plain.getId()),
                "body\n![x](local://1/new.png)", null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_IMAGE_ADD_FORBIDDEN.code());
                    assertThat(e.appError().messageArgs())
                            .containsExactly("local://1/new.png");
                });
        // 新增 HTML 图 → 同样拒绝
        assertThatThrownBy(() -> service.updateDocumentChunk(IdCodec.format(plain.getId()),
                "body <img src=\"local://2/new.png\">", null, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_IMAGE_ADD_FORBIDDEN.code());
                    assertThat(e.appError().messageArgs())
                            .containsExactly("local://2/new.png");
                });

        // 已有图（Markdown + HTML 混排）保留后编辑 → 通过
        Chunk withImages = chunk(DOC, "![cap](local://1/a.png)\n<img class=\"k\" src=\" local://1/b.png \">tail");
        Chunk out = service.updateDocumentChunk(IdCodec.format(withImages.getId()),
                "![cap](local://1/a.png)\n<img class=\"k\" src=\" local://1/b.png \">edited", null, null);
        assertThat(out.getContentRevision()).isEqualTo(1);
    }

    @Test
    void removingImageDisablesItsOcrChild() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "![x](local://1/a.png) body");
        Chunk ocr = chunk(DOC, "OCR TEXT", "image_ocr");
        ocr.setImageInfo("[{\"url\":\"local://1/a.png\",\"originalUrl\":\"\",\"ocrText\":\"OCR TEXT\"}]");
        setParent(ocr, c);
        chunkMapper.updateById(ocr);

        service.updateDocumentChunk(IdCodec.format(c.getId()), "body", null, null);

        // 图被删 → image_ocr 子块停用（软停用），索引同步走完回到 ready
        Chunk after = repo.getChunkById(ocr.getId());
        assertThat(after.isIsEnabled()).isFalse();
        assertThat(after.getIndexStatus()).isEqualTo("ready");
    }

    @Test
    void keepingImageLeavesEnabledChildUntouched() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "![x](local://1/a.png) body");
        Chunk ocr = chunk(DOC, "OCR TEXT", "image_ocr");
        ocr.setImageInfo("[{\"url\":\"local://1/a.png\"}]");
        setParent(ocr, c);
        chunkMapper.updateById(ocr);
        OffsetDateTime before = repo.getChunkById(ocr.getId()).getUpdatedAt();

        service.updateDocumentChunk(IdCodec.format(c.getId()), "![x](local://1/a.png) edited body", null, null);

        // 图仍在：子块已 enabled 且 ready → 完全跳过（updated_at 不刷新）
        Chunk after = repo.getChunkById(ocr.getId());
        assertThat(after.isIsEnabled()).isTrue();
        assertThat(after.getUpdatedAt()).isEqualTo(before);
    }

    // ── writableChunk 四类错误 + moving 409 ───────────────────────────────

    @Test
    void writableChunkErrorFamilies() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");

        // 1. 租户缺 → 401 workspace context unavailable
        TenantContext.clear();
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(c.getId())))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(401);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.WORKSPACE_CONTEXT_UNAVAILABLE.code());
                });
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("5001"), "owner", false, "5001", false);

        // 2. chunk 缺 → 404 chunk not found
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(999_999L)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(404);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_NOT_FOUND_WRITE.code());
                });

        // 3. knowledge 缺 → 404 knowledge not found
        Chunk orphan = chunk(9997L, "body");
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(orphan.getId())))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(404);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.KNOWLEDGE_ROW_NOT_FOUND.code());
                });

        // 4. chunk 不在 knowledge 的 KB 上 → 403
        Chunk mismatched = chunk(DOC, "body");
        jdbc.update("UPDATE chunks SET knowledge_base_id = 999 WHERE id = ?", mismatched.getId());
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(mismatched.getId())))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(403);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.CHUNK_KB_MISMATCH.code());
                });

        // 5. moving 中的文档 → 409（RejectMovingKnowledge）
        Knowledge moving = knowledge(MOVING_DOC, KB,
                json("{\"_knowledge_transfer\":{\"operation\":\"move\",\"phase\":\"moving\"}}"));
        Chunk movingChunk = chunk(MOVING_DOC, "body");
        assertThat(moving.getMetadata()).isNotNull();
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(movingChunk.getId())))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(409);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.MOVE_IN_PROGRESS.code());
                });
        // phase 非 moving → 放行
        jdbc.update("UPDATE knowledges SET metadata = ? WHERE id = ?",
                json("{\"_knowledge_transfer\":{\"operation\":\"move\",\"phase\":\"done\"}}").toString(),
                MOVING_DOC);
        service.deleteChunk(IdCodec.format(movingChunk.getId()));
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM chunks WHERE id = ?", OffsetDateTime.class, movingChunk.getId()))
                .isNotNull();
    }

    // ── Revert ─────────────────────────────────────────────────────────────

    @Test
    void revertDocumentChunkRestoresSnapshotContentAndBumpsRevision() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "v2 body");
        jdbc.update("UPDATE chunks SET content_revision = 2 WHERE id = ?", c.getId());
        ChunkRevision snap = new ChunkRevision();
        snap.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        snap.setTenantId(TENANT);
        snap.setKnowledgeBaseId(KB);
        snap.setKnowledgeId(DOC);
        snap.setChunkId(c.getId());
        snap.setRevision(1);
        snap.setContent("v1 body");
        snap.setEnabled(true);
        snap.setEditorId(OLD_EDITOR);
        snap.setEditSource("user");
        snap.setEditedAt(PAST);
        snap.setCreatedAt(PAST);
        revisionMapper.insert(snap);

        Chunk out = service.revertDocumentChunk(IdCodec.format(c.getId()), 1, null);

        assertThat(out.getContent()).isEqualTo("v1 body");
        assertThat(out.getContentRevision()).isEqualTo(3);
        assertThat(sourceContent(c.getId())).isEqualTo("v2 body"); // 惰性回填的是回滚前正文
        // 回滚本身也产生快照（revision=2，内容是回滚前的 v2 body）
        List<ChunkRevision> revisions = repo.listChunkRevisions(c.getId());
        assertThat(revisions).extracting(ChunkRevision::getRevision).containsExactly(2, 1);
        assertThat(revisions.get(0).getContent()).isEqualTo("v2 body");
        assertThat(indexStatus(c.getId())).isEqualTo("ready");
    }

    @Test
    void revertDocumentChunkUnknownRevisionIsBadRequestWithGormText() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");

        // 未知 revision → 400（业务码直接对外，文案 record not found）
        assertThatThrownBy(() -> service.revertDocumentChunk(IdCodec.format(c.getId()), 9, null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(400);
                    assertThat(e.appError().code()).isEqualTo(1001010156);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.RECORD_NOT_FOUND_BAD_REQUEST.code());
                });
    }

    // ── Upsert 生成问题 ────────────────────────────────────────────────────

    // ── DeleteChunk / DeleteChunksByKnowledgeID ───────────────────────────

    @Test
    void deleteChunkSoftDeletesThroughWritableGuard() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");

        service.deleteChunk(IdCodec.format(c.getId()));
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM chunks WHERE id = ?", OffsetDateTime.class, c.getId()))
                .isNotNull();
        // 软删后不可再写
        assertThatThrownBy(() -> service.deleteChunk(IdCodec.format(c.getId())))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(KnowledgeCode.CHUNK_NOT_FOUND_WRITE.code()));
    }

    @Test
    void deleteChunksByKnowledgeIdValidatesBeforeDeleting() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk a = chunk(DOC, "a");
        Chunk b = chunk(DOC, "b");

        // blank → 400 resource ID cannot be empty
        assertThatThrownBy(() -> service.deleteChunksByKnowledgeId("   "))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.RESOURCE_ID_REQUIRED.code());
                });
        // knowledge 缺失 → 404
        assertThatThrownBy(() -> service.deleteChunksByKnowledgeId(IdCodec.format(999_998L)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(404);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(KnowledgeCode.KNOWLEDGE_ROW_NOT_FOUND.code());
                });
        // 成功：软删该 knowledge 下全部块
        service.deleteChunksByKnowledgeId(IdCodec.format(DOC));
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM chunks WHERE id = ?", OffsetDateTime.class, a.getId()))
                .isNotNull();
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM chunks WHERE id = ?", OffsetDateTime.class, b.getId()))
                .isNotNull();
    }

    // ── rebuildParentContent ───────────────────────────────────────────────

    @Test
    void rebuildParentContentOverlaysEditedChildByOffsetAndBackfillsSource() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk parent = chunk(DOC, "AAAA.BBBB.CCCC.DDDD", "parent_text");
        parent.setStartAt(0);
        parent.setEndAt(19);
        chunkMapper.updateById(parent);

        Chunk child = chunk(DOC, "BBBB");
        child.setStartAt(5);
        child.setEndAt(9);
        child.setContentRevision(1);
        setParent(child, parent);
        chunkMapper.updateById(child);

        // 编辑子块触发 rebuild（bodyChanged && parent 非空）
        service.updateDocumentChunk(IdCodec.format(child.getId()), "XXXX", null, null);

        Chunk after = repo.getChunkById(parent.getId());
        assertThat(after.getContent()).isEqualTo("AAAA.XXXX.CCCC.DDDD");
        // 父块 source_content 首次回填（原解析原文不丢）
        assertThat(after.getSourceContent()).isEqualTo("AAAA.BBBB.CCCC.DDDD");
    }

    @Test
    void rebuildParentContentKeepsLatestEditAndAppendsConflictingBody() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk parent = chunk(DOC, "0123456789abcdefghij", "parent_text");
        parent.setStartAt(0);
        parent.setEndAt(20);
        parent.setSourceContent("0123456789abcdefghij");
        chunkMapper.updateById(parent);

        // 两个已编辑子块区间重叠：[2,6) 与 [4,10)
        Chunk newer = chunk(DOC, "NEW");
        newer.setStartAt(2);
        newer.setEndAt(6);
        newer.setContentRevision(1);
        newer.setUpdatedAt(NEWER);
        setParent(newer, parent);
        chunkMapper.updateById(newer);

        Chunk older = chunk(DOC, "OLD");
        older.setStartAt(4);
        older.setEndAt(10);
        older.setContentRevision(1);
        older.setUpdatedAt(OLDER);
        setParent(older, parent);
        chunkMapper.updateById(older);

        // 再编辑 newer 子块触发 rebuild；其当前正文 "NEW2" 落在 [2,6)
        service.updateDocumentChunk(IdCodec.format(newer.getId()), "NEW2", null, null);

        Chunk after = repo.getChunkById(parent.getId());
        // 最新编辑占住区间；被挤掉的 older 正文经 JoinChunkContent 追加（无重叠 → "\n\n" 相连）
        assertThat(after.getContent()).isEqualTo("01NEW26789abcdefghij\n\nOLD");
        assertThat(after.getSourceContent()).isEqualTo("0123456789abcdefghij");
    }

    // ── syncChunkIndex 执行体（2026-09-22 接线侧）────────────────────────────

    @Test
    void updateDocumentChunkMarksFailedWhenEmbeddingOutboundUnreachable() {
        kb(KB, true); // 策略开向量 → 需要 embedding 模型
        knowledge(DOC, KB);
        model(801L);
        jdbc.update("UPDATE knowledge_bases SET embedding_model_id = 801 WHERE id = ?", KB);
        Chunk c = chunk(DOC, "body");

        // 模型在、出站不可达（测试模型 baseUrl=127.0.0.1:1）→ 上层标 index_status=failed
        // 并返回 chunk（不抛）——index_status=failed 仍落库
        Chunk out = service.updateDocumentChunk(IdCodec.format(c.getId()), "edited", null, null);
        assertThat(out.getIndexStatus()).isEqualTo("failed");
        assertThat(indexStatus(c.getId())).isEqualTo("failed");
        // 行仍然保存（revision+1、快照在——UI 不能拿到假成功）
        assertThat(out.getContentRevision()).isEqualTo(1);
        assertThat(repo.listChunkRevisions(c.getId())).hasSize(1);
    }

    @Test
    void updateDocumentChunkMarksFailedWhenEmbeddingModelRowMissing() {
        kb(KB, true); // 策略开、模型行缺 → embedding 模型查询失败
        knowledge(DOC, KB);
        jdbc.update("UPDATE knowledge_bases SET embedding_model_id = 987654 WHERE id = ?", KB);
        Chunk c = chunk(DOC, "body");

        Chunk out = service.updateDocumentChunk(IdCodec.format(c.getId()), "edited", null, null);
        assertThat(out.getIndexStatus()).isEqualTo("failed");
        assertThat(indexStatus(c.getId())).isEqualTo("failed");
    }

    // ── ListChunkRevisions ─────────────────────────────────────────────────

    @Test
    void listChunkRevisionsReturnsDescOrder() {
        kb(KB, false);
        knowledge(DOC, KB);
        Chunk c = chunk(DOC, "body");
        for (int r : new int[] {1, 3, 2}) {
            ChunkRevision rev = new ChunkRevision();
            rev.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            rev.setTenantId(TENANT);
            rev.setKnowledgeBaseId(KB);
            rev.setKnowledgeId(DOC);
            rev.setChunkId(c.getId());
            rev.setRevision(r);
            rev.setContent("v" + r);
            rev.setEnabled(true);
            rev.setEditorId(null);
            rev.setEditSource("user");
            rev.setEditedAt(PAST);
            rev.setCreatedAt(PAST);
            revisionMapper.insert(rev);
        }
        assertThat(service.listChunkRevisions(IdCodec.format(c.getId())))
                .extracting(ChunkRevision::getRevision)
                .containsExactly(3, 2, 1);
    }
}
