package com.ragagent.knowledge.service.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.http.UrlBytesFetcher;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.InputSanitizer;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.KnowledgeIngest;
import com.ragagent.knowledge.api.error.DuplicateKnowledgeException;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTenants;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.KnowledgeAccessService;
import com.ragagent.knowledge.storage.LocalStorageService;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.support.KnowledgePaths;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 文档创建主路径：file / URL / manual / passage 四类入口及其编排。
 *
 * <p>每个入口的权限、参数校验、文件处理、持久化与解析触发顺序保持原语义；
 * 段落入口同步建 chunk 并索引。</p>
 */
@Service
public class DocumentImportService {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final KnowledgeAccessService access;
    private final KnowledgeRepository knowledgeRepository;
    private final ChunkRepository chunkRepository;
    private final ChunkVectorIndexer chunkVectorIndexer;
    private final TenantFileStorage fileStorage;
    private final KnowledgeIngest knowledgeIngest;

    public DocumentImportService(KnowledgeAccessService access,
                                 KnowledgeRepository knowledgeRepository,
                                 ChunkRepository chunkRepository,
                                 ChunkVectorIndexer chunkVectorIndexer,
                                 TenantFileStorage fileStorage,
                                 KnowledgeIngest knowledgeIngest) {
        this.access = access;
        this.knowledgeRepository = knowledgeRepository;
        this.chunkRepository = chunkRepository;
        this.chunkVectorIndexer = chunkVectorIndexer;
        this.fileStorage = fileStorage;
        this.knowledgeIngest = knowledgeIngest;
    }

    // ── 创建 ─────────────────────────────────────────────────────────────

    public Knowledge createFromFile(String kbId, byte[] fileContent, String fileName,
                                    String displayName, JsonNode customMetadata, String channel) {
        return createFromFile(kbId, fileContent, fileName, displayName, customMetadata, null, channel);
    }

    /**
     * @param processConfig 逐文档处理覆盖（可空，分块/引擎/图谱/OCR/推荐问题），
     *                      落在 {@code metadata.processOverrides}，解析时优先于 KB 级配置。
     */
    public Knowledge createFromFile(String kbId, byte[] fileContent, String fileName,
                                    String displayName, JsonNode customMetadata,
                                    JsonNode processConfig, String channel) {
        long kbIdValue = IdCodec.required(kbId, "knowledge_base_id");
        KnowledgeBase kb = access.requireKb(kbIdValue);
        long maxBytes = LocalStorageService.maxFileSizeBytes();
        if (fileContent.length > maxBytes) {
            throw BizException.of(KnowledgeCode.FILE_TOO_LARGE, 400,
                    String.valueOf(LocalStorageService.maxFileSizeMb()));
        }
        String hash = LocalStorageService.md5Hex(fileContent);
        // 重复文件检查
        Knowledge dup = knowledgeRepository.findDuplicateByHash(kbIdValue, hash);
        if (dup != null) {
            throw new DuplicateKnowledgeException(KnowledgeRowViews.rowView(dup),
                    KnowledgeCode.KNOWLEDGE_DUPLICATE_FILE);
        }
        // 前端把「目标目录」编码进 fileName（如 "2026/合同/a.pdf"，拖拽上传目录同理）；
        // 不拆会退化成「标题带目录前缀、目录本身不存在」——文件夹树按 folder_path 聚合。
        KnowledgePaths.UploadIdentity upload = KnowledgePaths.resolveUploadIdentity(fileName, displayName);
        String folderPath = upload.folderPath();
        String baseName = upload.fileName();
        String title = upload.title();
        String fileType = baseName.contains(".")
                ? baseName.substring(baseName.lastIndexOf('.') + 1).toLowerCase() : "";

        Knowledge k = newKnowledge(kb, "file", title, channel);
        k.setFileName(baseName);
        k.setFolderPath(folderPath);
        k.setFileType(fileType);
        k.setFileSize((long) fileContent.length);
        k.setFileHash(hash);
        k.setFilePath(fileStorage.save(KnowledgeTenants.tenantId(), IdCodec.format(k.getId()),
                baseName, fileContent));
        k.setCustomMetadata(mergeCustomMetadata(customMetadata));
        k.setMetadata(KnowledgeMetadataOverrides.merge(k.getMetadata(), processConfig));
        knowledgeRepository.insert(k);
        knowledgeIngest.enqueueProcessing(IdCodec.format(k.getId()));
        return k;
    }

    /** 拉取 URL 内容按文件入库（SSRF 在 controller；抓取口径与大小上限见 {@link UrlBytesFetcher}） */
    public Knowledge createFromUrl(String kbId, String url, String fileName, String fileType,
                                   String title, String channel) {
        long kbIdValue = IdCodec.required(kbId, "knowledge_base_id");
        KnowledgeBase kb = access.requireKb(kbIdValue);
        UrlBytesFetcher.FetchedUrl fetched = UrlBytesFetcher.fetchWithMeta(url, null);
        byte[] content = fetched.body();
        String hash = LocalStorageService.md5Hex(content);
        Knowledge dup = knowledgeRepository.findDuplicateBySource(kbIdValue, url);
        if (dup != null) {
            throw new DuplicateKnowledgeException(KnowledgeRowViews.rowView(dup),
                    KnowledgeCode.KNOWLEDGE_DUPLICATE_URL);
        }
        String fname = fileName != null && !fileName.isEmpty()
                ? fileName : KnowledgePaths.extractFileNameFromUrl(url);
        String resolvedType = UrlFileTypes.resolve(fileType, fname, fetched.contentType());
        // 标题优先级：显式 title > 页面 <title> > 文件名（URL 末段）
        String htmlTitle = "html".equals(resolvedType)
                ? HtmlTitles.extract(content, fetched.contentType()) : null;
        String resolvedTitle = title != null && !title.isEmpty() ? title
                : (htmlTitle != null ? htmlTitle : fname);
        Knowledge k = newKnowledge(kb, "file", resolvedTitle, channel);
        k.setSource(url);
        k.setFileName(fname);
        k.setFileType(resolvedType);
        k.setFileSize((long) content.length);
        k.setFileHash(hash);
        k.setFilePath(fileStorage.save(KnowledgeTenants.tenantId(), IdCodec.format(k.getId()),
                fname, content));
        k.setCustomMetadata(mergeCustomMetadata(null));
        knowledgeRepository.insert(k);
        knowledgeIngest.enqueueProcessing(IdCodec.format(k.getId()));
        return k;
    }

    /** status 仅 draft/publish */
    public Knowledge createManual(String kbId, String title, String content, String status,
                                  String channel) {
        KnowledgeBase kb = access.requireKb(IdCodec.required(kbId, "knowledge_base_id"));
        if (!"draft".equals(status) && !"publish".equals(status)) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_STATUS_INVALID, 400);
        }
        Knowledge k = newKnowledge(kb, "manual", title, channel);
        k.setSource("manual");
        k.setFileName(KnowledgePaths.ensureManualFileName(title));
        k.setFilePath("");
        k.setFileType("manual");
        k.setFileSize(0L);
        k.setFileHash("");
        // 入库后经 PG jsonb 规范化（键按长度+字节序），读回路径的 canonical 化在 PgJsonTypeHandler
        ObjectNode metadata = MAPPER.createObjectNode();
        metadata.put("content", content == null ? "" : content);
        metadata.put("format", "markdown");
        metadata.put("status", status);
        metadata.put("version", 1);
        metadata.put("updated_at", OffsetDateTime.now(ZoneOffset.UTC).toString());
        k.setMetadata(metadata);
        k.setCustomMetadata(mergeCustomMetadata(null));
        if ("draft".equals(status)) {
            k.setParseStatus("draft");
        }
        knowledgeRepository.insert(k);
        if ("publish".equals(status)) {
            knowledgeIngest.enqueueProcessing(IdCodec.format(k.getId()));
        }
        return k;
    }

    /**
     * 段落<b>直接成 chunk</b>（不经 docreader/chunker），
     * 同步建索引后立即可检索。临时知识库（建库后立即检索）专用。
     * <p>固定语义：type="passage"、title 零值 ""、channel 空 → "web"；逐段 ValidateInput
     * 空段跳过后索引不回填）、Start/End 按码点数累计；终态
     * enable_status=enabled + processed_at + updated_at，parse_status 有文本 chunk 时
     * 保持 processing。</p>
     */
    public Knowledge createFromPassageSync(String kbId, List<String> passages, String channel) {
        KnowledgeBase kb = access.requireKb(IdCodec.required(kbId, "knowledge_base_id"));

        List<String> safePassages = new ArrayList<>(passages.size());
        for (int i = 0; i < passages.size(); i++) {
            String p = passages.get(i) == null ? "" : passages.get(i);
            String safe = InputSanitizer.validateInput(p);
            if (safe == null) {
                throw BizException.of(KnowledgeCode.PASSAGE_INVALID, 400, String.valueOf(i + 1));
            }
            safePassages.add(safe);
        }

        Knowledge k = newKnowledge(kb, "passage", "", channel);
        knowledgeRepository.insert(k);

        // 先原子翻 processing 再处理
        k.setParseStatus(Knowledge.PARSE_PROCESSING);
        k.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        knowledgeRepository.updateById(k);

        processPassagesSync(kb, k, safePassages);
        return k;
    }

    /**
     * 段落同步处理体：
     * 段落 1:1 成 chunk（空段跳过）→ 落库（前后链）→ 向量化 → 终态落库。
     */
    private void processPassagesSync(KnowledgeBase kb, Knowledge k, List<String> passages) {
        List<Chunk> chunks = new ArrayList<>(passages.size());
        int start = 0;
        int end = 0;
        Long prevId = null;
        for (int i = 0; i < passages.size(); i++) {
            String p = passages.get(i);
            if (p.isEmpty()) {
                continue;
            }
            end += p.codePointCount(0, p.length());
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Chunk c = new Chunk();
            c.setCreatedAt(now);
            c.setUpdatedAt(now);
            c.setTenantId(k.getTenantId());
            c.setKnowledgeId(k.getId());
            c.setKnowledgeBaseId(k.getKnowledgeBaseId());
            c.setContent(p);
            c.setSourceContent(p);
            c.setChunkIndex(i); // 段落索引
            c.setStartAt(start);
            c.setEndAt(end);
            c.setChunkType("text");
            c.setIsEnabled(true); // true（实体默认亦为 true）
            c.setPreChunkId(prevId);
            chunks.add(c);
            prevId = c.getId();
            start = end;
        }
        for (int i = 0; i < chunks.size(); i++) {
            if (i + 1 < chunks.size()) {
                chunks.get(i).setNextChunkId(chunks.get(i + 1).getId());
            }
            chunkRepository.insert(chunks.get(i));
        }
        if (!chunks.isEmpty()) {
            chunkVectorIndexer.updateChunkVector(kb.getId(), chunks);
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        k.setParseStatus(chunks.isEmpty() ? Knowledge.PARSE_COMPLETED : Knowledge.PARSE_PROCESSING);
        k.setEnableStatus("enabled");
        k.setProcessedAt(now);
        k.setUpdatedAt(now);
        knowledgeRepository.updateById(k);
    }

    private Knowledge newKnowledge(KnowledgeBase kb, String type, String title, String channel) {
        Knowledge k = new Knowledge();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        k.setCreatedAt(now);
        k.setUpdatedAt(now);
        k.setTenantId(KnowledgeTenants.tenantId());
        k.setKnowledgeBaseId(kb.getId());
        k.setType(type);
        // Source 按来源各异——file 上传为零值 ""，url 记 url，manual 记 manual
        k.setTitle(title == null ? "" : title);
        k.setParseStatus(Knowledge.PARSE_PENDING);
        k.setEnableStatus("disabled"); // 契约样例锁定：上传后 disabled，处理完成转 enabled
        k.setEmbeddingModelId(kb.getEmbeddingModelId());
        k.setChannel(channel == null || channel.isEmpty() ? "web" : channel); // 缺省 web
        k.setFolderPath(""); // PG 列 NOT NULL，空串为缺省
        return k;
    }

    private static JsonNode mergeCustomMetadata(JsonNode provided) {
        if (provided != null && provided.isObject()) {
            return provided;
        }
        return MAPPER.createObjectNode();
    }
}
