package com.ragagent.knowledge.service.management;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.InputSanitizer;
import com.ragagent.framework.text.CleanInvalidUtf8;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.KnowledgeIngest;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTenants;
import com.ragagent.knowledge.dto.doc.UpdateKnowledgeRequest;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.KnowledgeAccessService;
import com.ragagent.knowledge.storage.LocalStorageService;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.support.KnowledgePaths;
import com.ragagent.storage.fileserve.OpenedFile;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 知识文件/行写面：manual 知识更新（全列写语义）、文件下载流、图片信息更新与
 * 图片子块维护。
 */
@Service
public class KnowledgeFileService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeFileService.class);
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final ChunkVectorIndexer chunkVectorIndexer;
    private final KnowledgeAccessService access;
    private final KnowledgeFolderService folderService;
    private final TenantFileStorage fileStorage;
    private final KnowledgeRepository knowledgeRepository;
    private final ChunkRepository chunkRepository;
    private final KnowledgeIngest knowledgeIngest;

    public KnowledgeFileService(
                            KnowledgeRepository knowledgeRepository,
                            ChunkRepository chunkRepository,
                            ChunkVectorIndexer chunkVectorIndexer,
                            KnowledgeAccessService access,
                            KnowledgeFolderService folderService,
                            TenantFileStorage fileStorage,
                            KnowledgeIngest knowledgeIngest) {
        this.chunkRepository = chunkRepository;
        this.chunkVectorIndexer = chunkVectorIndexer;
        this.access = access;
        this.folderService = folderService;
        this.fileStorage = fileStorage;
        this.knowledgeRepository = knowledgeRepository;
        this.knowledgeIngest = knowledgeIngest;
    }

    public Knowledge updateManualKnowledge(String id, String title, String content,
                                           String status, String channel) {
        if (content == null && title == null && status == null && channel == null) {
            throw BizException.of(KnowledgeCode.MANUAL_REQUEST_EMPTY, 400);
        }
        String cleanContent = InputSanitizer.cleanMarkdown(content == null ? "" : content);
        if (cleanContent.trim().isEmpty()) {
            throw BizException.of(KnowledgeCode.MANUAL_CONTENT_EMPTY, 400);
        }
        if (cleanContent.length() > 200000) {
            throw BizException.of(KnowledgeCode.MANUAL_CONTENT_TOO_LONG, 400);
        }
        String safeTitle = InputSanitizer.validateInput(title == null ? "" : title);
        if (safeTitle == null) {
            throw BizException.of(KnowledgeCode.MANUAL_TITLE_INVALID, 400);
        }
        String normalizedStatus = status == null ? "" : status.trim().toLowerCase();
        if (normalizedStatus.isEmpty()) {
            normalizedStatus = "draft";
        }
        if (!"draft".equals(normalizedStatus) && !"publish".equals(normalizedStatus)) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_STATUS_INVALID, 400);
        }

        long knowledgeId = IdCodec.required(id, "knowledge_id");
        Knowledge existing = folderService.loadKnowledgeWrite(IdCodec.format(knowledgeId));
        if (!"manual".equals(existing.getType())) {
            throw BizException.of(KnowledgeCode.MANUAL_ONLY_EDITABLE, 400);
        }
        KnowledgeBase kb = access.requireKb(existing.getKnowledgeBaseId());

        int version = 1;
        JsonNode oldMeta = existing.getMetadata();
        if (oldMeta != null && oldMeta.hasNonNull("version")) {
            version = oldMeta.path("version").asInt(0) + 1;
            if (version <= 1) {
                version = 1;
            }
        }
        ObjectNode meta = MAPPER.createObjectNode();
        meta.put("content", cleanContent);
        meta.put("format", "markdown");
        meta.put("status", normalizedStatus);
        meta.put("version", version);
        meta.put("updated_at", OffsetDateTime.now(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")));

        if (!safeTitle.isEmpty()) {
            existing.setTitle(safeTitle);
        } else if (existing.getTitle() == null || existing.getTitle().isEmpty()) {
            existing.setTitle("手工知识-" + DateTimeFormatter
                    .ofPattern("yyyyMMdd-HHmmss").format(OffsetDateTime.now()));
        }
        existing.setFileName(KnowledgePaths.ensureManualFileName(existing.getTitle()));
        existing.setFileType("manual");
        existing.setType("manual");
        existing.setSource("manual");
        existing.setEnableStatus("disabled");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        existing.setUpdatedAt(now);
        existing.setEmbeddingModelId(kb.getEmbeddingModelId());

        if ("draft".equals(normalizedStatus)) {
            existing.setParseStatus("draft");
            existing.setDescription("");
            existing.setProcessedAt(null);
          updateKnowledgeRow(existing, meta);
            existing.setMetadata(meta);
            return existing;
        }

        // Publish：pending + 异步清理重建
        existing.setParseStatus("pending");
        existing.setDescription("");
        existing.setProcessedAt(null);
        updateKnowledgeRow(existing, meta);
        existing.setMetadata(meta);
        knowledgeIngest.enqueueProcessing(IdCodec.format(existing.getId()));
        return existing;
    }


    /** title/description(指针)/custom_metadata 部分更新 */
    public Knowledge updateKnowledge(String id, UpdateKnowledgeRequest req) {
        long knowledgeId = IdCodec.required(id, "knowledge_id");
        Knowledge k = access.getKnowledge(knowledgeId);
        if (req != null) {
            if (req.title() != null) {
                k.setTitle(req.title());
            }
            if (req.description() != null) {
                k.setDescription(req.description().isNull() ? "" : req.description().asText());
                // description 显式更新联动 summary_status
                k.setSummaryStatus(k.getDescription().isEmpty() ? "none" : "completed");
            }
            JsonNode cm = req.customMetadata();
            if (cm != null) {
                k.setCustomMetadata(cm.isObject() ? cm : MAPPER.createObjectNode());
            }
        }
        k.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        knowledgeRepository.updateById(k);
        return access.getKnowledge(knowledgeId);
    }

    /**
     * 全列写（DeletedAt/PendingSubtasksCount 除外）：
     * description=""/processed_at=NULL 这类零值也必须落库，不能走 MP 默认的跳空列。
     */
    /** 语句体在 {@code repository.KnowledgeRepository#updateRow}，此处保留薄委托（调用方不变）。 */
    public void updateKnowledgeRow(Knowledge k, JsonNode metadata) {
        knowledgeRepository.updateRow(k, metadata);
    }

    /** 下载文件名清洗：换行/制表删除、斜杠转连字符、引号转单引号、
     *  空白回落 untitled、补 .md 后缀。 */
    public static String sanitizeManualDownloadFilename(String title) {
        String safeName = title == null ? "" : title
                .replace("\n", "").replace("\r", "").replace("\t", "")
                .replace("/", "-").replace("\\", "-").replace("\"", "'");
        if (safeName.trim().isEmpty()) {
            safeName = "untitled";
        }
        if (!safeName.toLowerCase().endsWith(".md")) {
            safeName = safeName + ".md";
        }
        return safeName;
    }

    /** 文件流的打开句柄（filename 是清洗后的下载名；manual = 内存流）。 */
    public record KnowledgeFileStream(String filename,
            OpenedFile opened, boolean manual) {
    }

    /**
     * 打开知识文件流。manual 知识直接读 metadata.content，文档走存储层
     * （本地可 seek → 支持 Range；云按 provider 能力）。不整份读入内存。
     */
    public KnowledgeFileStream openKnowledgeFile(String id) {
        Knowledge knowledge = knowledgeRepository.findById(IdCodec.required(id, "knowledge_id"));
        if (knowledge == null) {
            throw BizException.of(KnowledgeCode.RECORD_NOT_FOUND, 404);
        }
        if ("manual".equals(knowledge.getType())) {
            String content = knowledge.getMetadata() != null
                    && knowledge.getMetadata().hasNonNull("content")
                    ? knowledge.getMetadata().get("content").asText() : "";
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            return new KnowledgeFileStream(sanitizeManualDownloadFilename(knowledge.getTitle()),
                    OpenedFile.ofStream(
                            new ByteArrayInputStream(bytes), bytes.length),
                    true);
        }
        String filePath = knowledge.getFilePath() == null ? "" : knowledge.getFilePath();
        return new KnowledgeFileStream(knowledge.getFileName(),
                fileStorage.open(KnowledgeTenants.tenantId(), filePath), false);
    }

    /**
     * chunk 归属校验（403）、子块 caption/OCR 同步、缺块补建、
     * {@code updateChunkVector(updateChunks + addChunks)}（模型 ID 空 → 1007
     * "model ID cannot be empty"，契约样例锁定）、
     * knowledge.file_hash = md5(knowledgeID+fileHash+imageInfo)。
     */
    @Transactional
    public void updateImageInfo(String knowledgeId, String chunkId, String rawImageInfo) {
        long knowledgeIdValue = IdCodec.required(knowledgeId, "knowledge_id");
        long chunkIdValue = IdCodec.required(chunkId, "chunk_id");
        Knowledge knowledge = folderService.loadKnowledgeWrite(IdCodec.format(knowledgeIdValue));
        String imageInfo = CleanInvalidUtf8.clean(rawImageInfo == null ? "" : rawImageInfo);
        final JsonNode images;
        try {
            images = MAPPER.readTree(imageInfo);
        } catch (Exception e) {
            // 只保留解析器首行信息（Jackson 的完整 message 附带源码片段与位置，噪声大）
            String detail = e.getMessage() == null ? "parse failed" : e.getMessage().split("\n", 2)[0];
            throw BizException.of(KnowledgeCode.IMAGE_INFO_INVALID, 500, detail);
        }
        if (!images.isArray() || images.size() != 1) {
            log.warn("Expected exactly one image info, got {}",
                    images.isArray() ? images.size() : -1);
            return; // 不满足结构 → 静默跳过（响应仍 200）
        }
        JsonNode image = images.get(0);

        Chunk chunk = chunkRepository.findByIdOrNull(chunkIdValue);
        if (chunk == null) {
            // 父块缺失 "chunk not found"（handler 包 500）
            throw BizException.of(KnowledgeCode.CHUNK_NOT_FOUND, 500);
        }
        if (!Objects.equals(chunk.getId(), knowledge.getId())
                || !Objects.equals(chunk.getKnowledgeId(), knowledge.getId())
                || !Objects.equals(chunk.getTenantId(), knowledge.getTenantId())
                || !Objects.equals(chunk.getKnowledgeBaseId(), knowledge.getKnowledgeBaseId())) {
            throw BizException.of(KnowledgeCode.CHUNK_DOC_MISMATCH, 403);
        }
        chunk.setImageInfo(imageInfo);
        List<Chunk> chunkChildren = chunkRepository.listChunkByParentId(chunkIdValue);

        List<Chunk> updateChunks = new ArrayList<>();
        updateChunks.add(chunk);
        List<Chunk> addChunks = new ArrayList<>();
        boolean hasOcr = false;
        boolean hasCaption = false;
        String originalUrl = image.path("originalUrl").asText("");
        String caption = image.path("caption").asText("");
        String ocrText = image.path("ocrText").asText("");
        for (Chunk child : chunkChildren) {
            JsonNode childImages;
            try {
                childImages = MAPPER.readTree(child.getImageInfo() == null ? "" : child.getImageInfo());
            } catch (Exception e) {
                continue; // 单块失败仅告警
            }
            if (!childImages.isArray() || childImages.isEmpty()) {
                continue;
            }
            if (!originalUrl.equals(childImages.get(0).path("originalUrl").asText(""))) {
                continue;
            }
            switch (child.getChunkType() == null ? "" : child.getChunkType()) {
                case "image_caption" -> {
                    hasCaption = true;
                    if (!caption.equals(childImages.get(0).path("caption").asText(""))) {
                        child.setContent(caption);
                        child.setImageInfo(imageInfo);
                        updateChunks.add(child);
                    }
                }
                case "image_ocr" -> {
                    hasOcr = true;
                    if (!ocrText.equals(childImages.get(0).path("ocrText").asText(""))) {
                        child.setContent(ocrText);
                        child.setImageInfo(imageInfo);
                        updateChunks.add(child);
                    }
                }
                default -> {
                }
            }
        }
        if (!hasCaption && !caption.isEmpty()) {
            addChunks.add(newImageChunk(knowledge, chunk, "image_caption", caption, imageInfo));
        }
        if (!hasOcr && !ocrText.isEmpty()) {
            addChunks.add(newImageChunk(knowledge, chunk, "image_ocr", ocrText, imageInfo));
        }
        //：外部索引副作用移出事务——写库前先过"可索引"校验（1007/404 仍在事务内抛，且
        // 一行都不写），真正的 delete+batchIndex 排到提交后执行，回滚则一次都不执行。
        chunkVectorIndexer.assertIndexable(chunk.getKnowledgeBaseId());
        for (Chunk c : addChunks) {
            chunkRepository.insert(c);
        }
        for (Chunk c : updateChunks) {
            chunkRepository.updateById(c);
        }
        // 向量同步（更新既有 + 新增图片子块两批）：
        // 内部过 NeedsEmbedding（策略判定在 ChunkVectorIndexer）→ GetEmbeddingModel；
        // 模型 ID 空 → 1007 "model ID cannot be empty"（契约样例 kg-image-update/again 钉住）
        List<Chunk> vectorChunks = new ArrayList<>(updateChunks.size() + addChunks.size());
        vectorChunks.addAll(updateChunks);
        vectorChunks.addAll(addChunks);
        //：提交后执行（本地事务回滚不了外部索引的 delete/batchIndex）。
        afterCommit(() -> chunkVectorIndexer.updateChunkVector(chunk.getKnowledgeBaseId(), vectorChunks));
        // 对照：knowledge.file_hash = calculateStr(knowledgeID, fileHash, imageInfo)
        Knowledge fresh = knowledgeRepository.findById(knowledgeIdValue);
        if (fresh != null) {
            String fileHash = LocalStorageService.md5Hex((IdCodec.format(knowledgeIdValue)
                    + (fresh.getFileHash() == null
                    ? "" : fresh.getFileHash()) + imageInfo)
                    .getBytes(StandardCharsets.UTF_8));
            knowledgeRepository.updateFileHash(fresh.getId(), fileHash, OffsetDateTime.now(ZoneOffset.UTC));
        }
    }

    private static Chunk newImageChunk(Knowledge k, Chunk parent, String type,
                                       String content, String imageInfo) {
        Chunk c = new Chunk();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        c.setTenantId(k.getTenantId());
        c.setKnowledgeId(parent.getKnowledgeId());
        c.setKnowledgeBaseId(parent.getKnowledgeBaseId());
        c.setContent(content);
        c.setChunkType(type);
        c.setParentChunkId(parent.getId());
        c.setImageInfo(imageInfo);
        c.setIsEnabled(true);
        return c;
    }

    /**
 * 把外部副作用排到**事务提交后**执行——回滚时一次都不执行。无事务上下文（直调 /
 * 单测）内联执行，行为不变。提交后失败只记日志：DB 已提交，不能把成功请求变成 500；
 * 幂等重试 / 索引意图 outbox 化见 后续（方案）。
 */
    static void afterCommit(Runnable externalEffect) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            runQuietly(externalEffect);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runQuietly(externalEffect);
            }
        });
    }

    private static void runQuietly(Runnable effect) {
        try {
            effect.run();
        } catch (RuntimeException e) {
            log.error("[K7] post-commit external index failed", e);
        }
    }
}
