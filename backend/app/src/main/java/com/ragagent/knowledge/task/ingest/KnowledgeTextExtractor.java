package com.ragagent.knowledge.task.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.text.ContentTypeByFilename;
import com.ragagent.knowledge.api.image.ImageRefRewriter;
import com.ragagent.knowledge.api.parser.ParserEngineRules;
import com.ragagent.knowledge.client.DocReaderClient;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseChunkingConfig;
import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.service.document.ProcessOverridesResolver;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.knowledge.storage.TenantFileStorage;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 入库阶段一：取文本。
 *
 * <p>manual 直接读 {@code metadata.content}；文件经 docreader 解析，图片引用落盘并重写 URL，
 * 随后交给图片 OCR 在引用下方补文字。阶段 span 记录文件类型/名称与字符量；失败只收口 span，
 * 异常向上抛给 worker。</p>
 */
public final class KnowledgeTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeTextExtractor.class);

    private final TenantFileStorage fileStorage;
    private final ExtractedImageStore extractedImageStore;
    private final DocReaderClient docReader;
    private final KnowledgeBaseRepository kbRepository;
    private final KnowledgeImageOcr imageOcr;
    /** 音视频分支：DocReader 不认视频，这两类走抽音轨 + ASR。 */
    private final KnowledgeMediaTranscriber mediaTranscriber;
    private final SpanRecorder spanTracker;

    public KnowledgeTextExtractor(TenantFileStorage fileStorage,
            ExtractedImageStore extractedImageStore,
            DocReaderClient docReader,
            KnowledgeBaseRepository kbRepository,
            KnowledgeImageOcr imageOcr,
            KnowledgeMediaTranscriber mediaTranscriber,
            SpanRecorder spanTracker) {
        this.fileStorage = fileStorage;
        this.extractedImageStore = extractedImageStore;
        this.docReader = docReader;
        this.kbRepository = kbRepository;
        this.imageOcr = imageOcr;
        this.mediaTranscriber = mediaTranscriber;
        this.spanTracker = spanTracker;
    }

    String extract(Knowledge k, int attempt, String knowledgeId) throws Exception {
        if ("manual".equals(k.getType())) {
            String content = k.getMetadata() != null && k.getMetadata().hasNonNull("content")
                    ? k.getMetadata().get("content").asText() : "";
            return imageOcr.enrich(k, content, attempt, knowledgeId, resolveOcrEnabled(k));
        }
        if (mediaTranscriber != null && mediaTranscriber.supports(k)) {
            byte[] mediaBytes = fileStorage.read(
                    k.getTenantId() == null ? 0L : k.getTenantId(), k.getFilePath());
            SpanRef mediaSpan = beginStageSpan(attempt, knowledgeId,
                    KnowledgeProcessingSpan.STAGE_DOC_READER,
                    Map.of(
                            "file_type", k.getFileType() == null ? "" : k.getFileType(),
                            "file_name", k.getFileName() == null ? "" : k.getFileName(),
                            "parser", "media"));
            String mediaMarkdown;
            try {
                mediaMarkdown = mediaTranscriber.render(k, mediaBytes);
            } catch (RuntimeException e) {
                failStageSpan(mediaSpan, "MEDIA_TRANSCRIBE_FAILED",
                        e.getMessage() == null ? e.toString() : e.getMessage(), e);
                throw e;
            }
            endStageSpan(mediaSpan, Map.of("chars", mediaMarkdown.length()));
            return mediaMarkdown;
        }
        SpanRef docSpan = beginStageSpan(attempt, knowledgeId,
                KnowledgeProcessingSpan.STAGE_DOC_READER,
                Map.of(
                        "file_type", k.getFileType() == null ? "" : k.getFileType(),
                        "file_name", k.getFileName() == null ? "" : k.getFileName()));
        String markdown;
        try {
            byte[] content = fileStorage.read(
                    k.getTenantId() == null ? 0L : k.getTenantId(), k.getFilePath());
            // 网页只送主体给解析器：导航/页头/页脚不进正文（抽取失败时退回原文）
            if ("html".equals(k.getFileType())) {
                content = HtmlMainContent.extract(content);
            }
            DocReaderClient.ParseResult parsed = docReader.read(
                    content, k.getFileName(), k.getFileType(), k.getTitle(),
                    resolveParserEngine(k));
            List<ImageRefRewriter.RefRow> rows = parsed.imageRefs() == null ? List.of()
                    : parsed.imageRefs().stream().map(r -> new ImageRefRewriter.RefRow(
                            r.originalRef(), r.filename(), r.mimeType(), r.imageData())).toList();
            markdown = extractedImageStore.storeAndRewrite(k, rows, parsed.markdown());
            // 图片文档补一级标题：与音视频分块结构对齐（标题 → 图片 → 图内文字）
            markdown = withTitleHeading(k, markdown);
            // 图片引用登记到 metadata.mediaRefs，检索时随结果带给模型
            if (mediaTranscriber != null) {
                mediaTranscriber.recordImageRefs(k, markdown);
            }
        } catch (RuntimeException e) {
            failStageSpan(docSpan, "DOCREADER_FAILED",
                    e.getMessage() == null ? e.toString() : e.getMessage(), e);
            throw e;
        }
        endStageSpan(docSpan, Map.of("chars", markdown.length()));
        // OCR 会先在图片引用后插 `## image text`；信息块最后插，才能紧贴图片下方。
        markdown = imageOcr.enrich(k, markdown, attempt, knowledgeId, resolveOcrEnabled(k));
        return withImageInfo(k, markdown);
    }

    /** 图片类文档：正文最前面补 `# {标题}`（已有标题则不动）。 */
    private static String withTitleHeading(Knowledge k, String markdown) {
        if (markdown == null || markdown.isBlank()
                || !ContentTypeByFilename.isImageExt(k.getFileType())) {
            return markdown;
        }
        if (markdown.stripLeading().startsWith("# ")) {
            return markdown;
        }
        String title = k.getTitle() == null || k.getTitle().isBlank()
                ? (k.getFileName() == null ? "image" : k.getFileName())
                : k.getTitle().trim();
        return "# " + title + "\n\n" + markdown;
    }

    /**
     * 图片文档在图片行下方补 `- file:` / `- image:` 信息块（与音视频分块的信息结构对齐）。
     *
     * <p>调用点在 OCR 之后：OCR 先把 {@code ## image text} 插到图片引用后面，这里再把
     * 信息块插到图片行末尾，位置就是“图片下方、图内文字上方”。</p>
     */
    static String withImageInfo(Knowledge k, String markdown) {
        if (markdown == null || markdown.isBlank()
                || !ContentTypeByFilename.isImageExt(k.getFileType())) {
            return markdown;
        }
        Matcher m = KnowledgeMediaTranscriber.IMAGE_REF.matcher(markdown);
        if (!m.find()) {
            return markdown;
        }
        String ref = m.group(1);
        if (markdown.contains("- image: " + ref)) {
            return markdown;
        }
        String name = k.getFileName();
        if (name == null || name.isBlank()) {
            name = k.getTitle() == null || k.getTitle().isBlank() ? "image" : k.getTitle();
        }
        int lineEnd = markdown.indexOf('\n', m.end());
        boolean atEnd = lineEnd < 0;
        if (atEnd) {
            lineEnd = markdown.length();
        }
        String info = "\n\n- file: " + name + "\n- image: " + ref + (atEnd ? "\n" : "");
        return markdown.substring(0, lineEnd) + info + markdown.substring(lineEnd);
    }

    /**
     * KB 级「图片 OCR」开关：{@code imageProcessingConfig.ocrEnabled}，缺省开启。
     *
     * <p>只有显式 false 才关闭；KB 读不到（含知识库已删）时按开启处理，与产品默认一致。</p>
     */
    boolean resolveOcrEnabled(Knowledge k) {
        // 逐文档覆盖优先（上传/重解析时带过来的 imageProcessingConfig.ocrEnabled）
        Boolean override = ocrOverride(k);
        if (override != null) {
            return override;
        }
        Long kbId = k.getKnowledgeBaseId();
        if (kbId == null) {
            return true;
        }
        try {
            KnowledgeBase kb = kbRepository.findByIdOnly(kbId);
            if (kb == null || kb.getImageProcessingConfig() == null) {
                return true;
            }
            return kb.getImageProcessingConfig().isOcrEnabled();
        } catch (RuntimeException e) {
            log.warn("resolve ocr switch failed for knowledge {}", k.getId(), e);
            return true;
        }
    }

    /** {@code metadata.processOverrides.imageProcessingConfig.ocrEnabled}，没有则 null。 */
    private Boolean ocrOverride(Knowledge k) {
        JsonNode metadata = k.getMetadata();
        if (metadata == null || !metadata.isObject()) {
            return null;
        }
        JsonNode value = metadata.path("processOverrides")
                .path("imageProcessingConfig")
                .path("ocrEnabled");
        return value.isBoolean() ? value.booleanValue() : null;
    }

    /**
     * KB 级 {@code parserEngineRules} → 引擎名；未配置/不命中返回空（docreader 默认路由）。
     *
     * <p>这是该配置的唯一消费点。</p>
     */
    String resolveParserEngine(Knowledge k) {
        // 逐文档规则优先（上传/重解析弹窗里按文件类型指定的引擎）
        JsonNode docRules = ProcessOverridesResolver.parserEngineRules(k);
        if (docRules != null) {
            String fileType = ParserEngineRules.normalize(k.getFileType());
            for (JsonNode rule : docRules) {
                JsonNode types = rule.path("fileTypes");
                if (!types.isArray() || !rule.path("engine").isTextual()) {
                    continue;
                }
                for (JsonNode candidate : types) {
                    if (ParserEngineRules.normalize(candidate.asText("")).equals(fileType)) {
                        return rule.path("engine").asText().trim();
                    }
                }
            }
            // 覆盖里没命中：回落到 KB 规则（上传弹窗默认会带一份 KB 快照，
            // 未命中即视为"这份覆盖没管这个类型"，而不是把引擎清空）
        }
        Long kbId = k.getKnowledgeBaseId();
        if (kbId == null) {
            return "";
        }
        try {
            KnowledgeBase kb = kbRepository.findByIdOnly(kbId);
            if (kb == null) {
                return "";
            }
            List<KnowledgeBaseChunkingConfig.ParserEngineRule> rules =
                    kb.getChunkingConfig().getParserEngineRules();
            if (rules == null || rules.isEmpty()) {
                return "";
            }
            String fileType = ParserEngineRules.normalize(k.getFileType());
            for (KnowledgeBaseChunkingConfig.ParserEngineRule rule : rules) {
                if (rule.getFileTypes() == null || rule.getEngine() == null) {
                    continue;
                }
                for (String candidate : rule.getFileTypes()) {
                    if (ParserEngineRules.normalize(candidate).equals(fileType)) {
                        return rule.getEngine().trim();
                    }
                }
            }
            return "";
        } catch (RuntimeException e) {
            log.warn("resolve parser engine failed for knowledge {}", k.getId(), e);
            return "";
        }
    }

    private SpanRef beginStageSpan(int attempt, String knowledgeId,
            String stage, Map<String, Object> input) {
        if (attempt <= 0) {
            return null;
        }
        return spanTracker.beginStage(IdCodec.required(knowledgeId, "knowledge_id"), attempt, stage, input);
    }

    private void endStageSpan(SpanRef span, Map<String, Object> output) {
        if (span != null) {
            spanTracker.endSpan(span, output);
        }
    }

    private void failStageSpan(SpanRef span, String code, String message,
            Throwable error) {
        if (span != null) {
            spanTracker.failSpan(span, code, message, error);
        }
    }
}
