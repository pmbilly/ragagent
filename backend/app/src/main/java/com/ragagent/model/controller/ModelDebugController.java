package com.ragagent.model.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.storage.config.UploadLimits;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.model.api.ModelCode;
import com.ragagent.model.assembler.ModelAssembler;
import com.ragagent.model.controller.vo.ModelDebugRespVo;
import com.ragagent.model.dto.ModelDebugAsrResponse;
import com.ragagent.model.dto.ModelDebugChatResponse;
import com.ragagent.model.dto.ModelDebugObservations;
import com.ragagent.model.dto.ModelDebugRequestPreview;
import com.ragagent.model.dto.ModelDebugResult;
import com.ragagent.model.dto.ModelDebugTarget;
import com.ragagent.model.service.ModelDebugFormParser;
import com.ragagent.model.service.ModelService;
import com.ragagent.model.service.ModelService.ModelNotFoundException;
import com.ragagent.modelruntime.api.AsrTranscriber;
import com.ragagent.modelruntime.api.ChatConfig;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.Embedder;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.api.RankResult;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.StreamResponse;
import com.ragagent.modelruntime.api.VlmPredictor;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 模型调试端点（POST /api/v1/models/{id}/debug）。
 *
 * <p>语义要点：</p>
 * <ul>
 *   <li>multipart 表单：input / options(JSON) / documents(JSON 数组) / file；</li>
 *   <li>五类模型分支：KnowledgeQA(流式 chat) / Embedding / Rerank / VLLM / ASR；</li>
 *   <li>运行时错误<b>不是</b> HTTP 错误——落在结果对象里（{@code ok=false} +
 *       {@code error} 原文），HTTP 恒 200；参数校验错误才是 400 错误信封；</li>
 *   <li>请求预览只含非密字段：extraConfig 过 {@code redactedDebugConfig}，
 *       customHeaders 只露头名。</li>
 * </ul>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/models", "/api/open/v1/models"})
@Tag(name = "Model")
public class ModelDebugController {


    /** 调试请求体字节上限。 */
    private static final int MAX_INPUT_BYTES = 64 * 1024;
    /** documents 上限。 */
    private static final int MAX_DOCUMENTS = 100;

    private final ModelService modelService;
    private final ModelRuntime runtimeFactory;
    private final AsrTranscriber asrTranscriber;
    private final ErrorMessageRenderer errorRenderer;

    public ModelDebugController(ModelService modelService, ModelRuntime runtimeFactory,
                                AsrTranscriber asrTranscriber, ErrorMessageRenderer errorRenderer) {
        this.modelService = modelService;
        this.runtimeFactory = runtimeFactory;
        this.asrTranscriber = asrTranscriber;
        this.errorRenderer = errorRenderer;
    }

    /** 调试面的错误正文：业务码按英文渲染（诊断面不跟随请求语言），其余沿用原文。 */
    private String errorText(RuntimeException e) {
        if (e instanceof BizException biz && biz.hasBusinessCode()) {
            return errorRenderer.render(biz.appError(), Locale.ENGLISH);
        }
        return e.getMessage();
    }

    @PostMapping("/{id}/debug")
    public ResponseEntity<ModelDebugRespVo> debugModel(@PathVariable("id") String id,
                                        @RequestParam(value = "input", required = false) String input,
                                        @RequestParam(value = "options", required = false) String optionsRaw,
                                        @RequestParam(value = "documents", required = false) String documentsRaw,
                                        @RequestParam(value = "file", required = false) MultipartFile file) {
        long startedNanos = System.nanoTime();
        id = LogSanitizer.sanitize(id);
        if (id == null || id.isEmpty()) {
            throw BizException.of(ModelCode.MODEL_ID_REQUIRED, 400);
        }

        ModelDebugTarget model;
        try {
            model = modelService.getDebugTarget(id);
        } catch (ModelNotFoundException e) {
            throw BizException.of(ModelCode.MODEL_NOT_FOUND, 404);
        }

        // ── 表单字段校验 ──
        if (input == null) {
            input = "";
        }
        if (input.getBytes(StandardCharsets.UTF_8).length > MAX_INPUT_BYTES) {
            throw BizException.of(ModelCode.DEBUG_INPUT_TOO_LONG, 400);
        }
        ModelDebugRequestPreview.Options opts = ModelDebugFormParser.parseOptions(optionsRaw);

        List<String> documents = null;
        if (documentsRaw != null && !documentsRaw.trim().isEmpty()) {
            documents = ModelDebugFormParser.parseDocuments(documentsRaw);
            if (documents.size() > MAX_DOCUMENTS) {
                throw BizException.of(ModelCode.DEBUG_DOCUMENTS_TOO_MANY, 400);
            }
        }

        // ── 可选文件 ──
        byte[] fileBytes = null;
        String fileName = "";
        long fileSize = 0;
        if (file != null && fileName(file) != null && !fileName(file).isEmpty()) {
            fileName = fileName(file);
            fileSize = file.getSize();
            long maxBytes = UploadLimits.maxFileSizeBytes();
            long maxMb = UploadLimits.maxFileSizeMb();
            if (fileSize > maxBytes) {
                throw BizException.of(ModelCode.DEBUG_FILE_TOO_LARGE, 400, String.valueOf(maxMb));
            }
            try {
                fileBytes = file.getBytes();
            } catch (Exception e) {
                throw BizException.of(ModelCode.DEBUG_FILE_READ_FAILED, 400);
            }
            if (fileBytes.length > maxBytes) {
                throw BizException.of(ModelCode.DEBUG_FILE_TOO_LARGE, 400, String.valueOf(maxMb));
            }
            fileSize = fileBytes.length;
        }

        ModelDebugRequestPreview requestPreview =
                requestPreview(model, input, documents, opts, fileName, fileSize);
        ModelDebugObservations.Builder observations = new ModelDebugObservations.Builder();

        return switch (model.type() == null ? "" : model.type()) {
            case "KnowledgeQA" -> debugChat(model, input, opts, startedNanos, requestPreview, observations);
            case "Embedding" -> debugEmbedding(model, input, startedNanos, requestPreview, observations);
            case "Rerank" -> debugRerank(model, input, documents, startedNanos, requestPreview, observations);
            case "VLLM" -> debugVlm(model, input, fileBytes, startedNanos, requestPreview, observations);
            case "ASR" -> debugAsr(model, fileBytes, fileName, startedNanos, requestPreview, observations);
            default -> throw BizException.of(ModelCode.DEBUG_MODEL_TYPE_UNSUPPORTED, 400);
        };
    }

    // ── KnowledgeQA ──────────────────────────────────────────────────────

    private ResponseEntity<ModelDebugRespVo> debugChat(ModelDebugTarget model, String input,
                                        ModelDebugRequestPreview.Options opts,
                                        long startedNanos,
                                        ModelDebugRequestPreview requestPreview,
                                        ModelDebugObservations.Builder observations) {
        if (input.trim().isEmpty()) {
            throw BizException.of(ModelCode.DEBUG_QUERY_REQUIRED, 400);
        }
        LlmChatClient instance;
        try {
            instance = runtimeFactory.getChatModel(model.id());
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        List<ChatMessage> messages = new ArrayList<>(2);
        if (opts.systemPrompt() != null && !opts.systemPrompt().trim().isEmpty()) {
            messages.add(new ChatMessage("system", opts.systemPrompt()));
        }
        messages.add(new ChatMessage("user", input));
        ChatOptions chatOpts = new ChatOptions();
        if (opts.temperature() != null) {
            chatOpts.setTemperature(opts.temperature());
        }
        if (opts.topP() != null) {
            chatOpts.setTopP(opts.topP());
        }
        if (opts.maxTokens() != null) {
            chatOpts.setMaxTokens(opts.maxTokens());
        }
        chatOpts.setThinking(opts.thinking());

        // 组 chat 配置 + thinking 观测
        ChatConfig chatConfig = runtimeFactory.chatConfigFor(new ModelRowView(
                model.id(), model.name(), model.type(), model.source(), model.status(),
                model.isDefault(), model.parameters()));
        String thinkingControl = runtimeFactory.effectiveThinkingControl(chatConfig);
        observations.stream(true);
        observations.requestedThinking(opts.thinking() != null && opts.thinking());
        observations.thinkingControl(thinkingControl);
        observations.thinkingParameterSent(opts.thinking() != null && !"none".equals(thinkingControl));

        ChatStream stream;
        try {
            stream = instance.chatStream(messages, chatOpts);
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        ModelDebugChatResponse resp = new ModelDebugChatResponse();
        String streamError = null;
        try {
            // 流式消费：适配器会在最后一个内容分片（done=true）之后再
            // 补一条带 usage 的终态 done 事件，因此看到 done 不能立刻停——
            // 改成「done 之后短超时排空队列」：终态事件由同一线程紧跟着 put，
            // 2 秒窗口足够覆盖调度交错；poll 超时 = 对 channel close 的模拟。
            boolean sawDone = false;
            while (true) {
                StreamResponse event = sawDone
                        ? stream.poll(2, java.util.concurrent.TimeUnit.SECONDS)
                        : stream.take();
                if (event == null) {
                    break;
                }
                resp.getStreamEvents().add(event);
                ResponseType type = event.getResponseType();
                if (type == ResponseType.THINKING) {
                    resp.setReasoningContent(
                            (resp.getReasoningContent() == null ? "" : resp.getReasoningContent())
                                    + event.getContent());
                } else if (type == ResponseType.ANSWER) {
                    resp.setContent(resp.getContent() + event.getContent());
                    if (event.getToolCalls() != null && !event.getToolCalls().isEmpty()) {
                        resp.setToolCalls(event.getToolCalls());
                    }
                    if (event.getFinishReason() != null && !event.getFinishReason().isEmpty()) {
                        resp.setFinishReason(event.getFinishReason());
                    }
                    if (event.getUsage() != null) {
                        resp.setUsage(event.getUsage());
                    }
                } else if (type == ResponseType.TOOL_CALL) {
                    if (event.getToolCalls() != null && !event.getToolCalls().isEmpty()) {
                        resp.setToolCalls(event.getToolCalls());
                    }
                } else if (type == ResponseType.ERROR) {
                    streamError = event.getContent();
                    break;
                }
                if (event.isDone()) {
                    sawDone = true;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            streamError = "interrupted";
        } finally {
            // A3：排空窗口结束 = 不再消费，关流终止上游（调试端点也要守消费者纪律）。
            stream.close();
        }
        // resp 恒非 null（consume 出错也返回部分结果）
        String reasoning = resp.getReasoningContent() == null ? "" : resp.getReasoningContent();
        observations.reasoningReturned(!reasoning.trim().isEmpty());
        observations.reasoningCharacters(reasoning.codePointCount(0, reasoning.length()));
        observations.answerCharacters(resp.getContent().codePointCount(0, resp.getContent().length()));
        return writeResult(startedNanos, requestPreview, resp, streamError, observations);
    }

    // ── Embedding ────────────────────────────────────────────────────────

    private ResponseEntity<ModelDebugRespVo> debugEmbedding(ModelDebugTarget model, String input,
                                             long startedNanos,
                                             ModelDebugRequestPreview requestPreview,
                                             ModelDebugObservations.Builder observations) {
        if (input.trim().isEmpty()) {
            throw BizException.of(ModelCode.DEBUG_INPUT_REQUIRED, 400);
        }
        Embedder instance;
        try {
            instance = runtimeFactory.getEmbeddingModel(model.id());
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        float[] vector = null;
        String error = null;
        try {
            vector = instance.embed(input);
        } catch (RuntimeException e) {
            error = errorText(e);
        }
        observations.dimension(vector == null ? 0 : vector.length);
        return writeResult(startedNanos, requestPreview, vector, error, observations);
    }

    // ── Rerank ───────────────────────────────────────────────────────────

    private ResponseEntity<ModelDebugRespVo> debugRerank(ModelDebugTarget model, String input,
                                          List<String> documents, long startedNanos,
                                          ModelDebugRequestPreview requestPreview,
                                          ModelDebugObservations.Builder observations) {
        if (input.trim().isEmpty() || documents == null || documents.isEmpty()) {
            throw BizException.of(ModelCode.DEBUG_QUERY_DOCUMENTS_REQUIRED, 400);
        }
        Reranker instance;
        try {
            instance = runtimeFactory.getRerankModel(model.id());
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        List<RankResult> results = null;
        String error = null;
        try {
            results = instance.rerank(input, documents);
        } catch (RuntimeException e) {
            error = errorText(e);
        }
        observations.resultCount(results == null ? 0 : results.size());
        return writeResult(startedNanos, requestPreview, results, error, observations);
    }

    // ── VLLM ─────────────────────────────────────────────────────────────

    private ResponseEntity<ModelDebugRespVo> debugVlm(ModelDebugTarget model, String input,
                                       byte[] fileBytes, long startedNanos,
                                       ModelDebugRequestPreview requestPreview,
                                       ModelDebugObservations.Builder observations) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw BizException.of(ModelCode.DEBUG_IMAGE_REQUIRED, 400);
        }
        ModelRowView vlmModel;
        try {
            vlmModel = runtimeFactory.getVlmModel(model.id());
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        // 装配（配置 + 构造期 SSRF 校验 + 观测装饰 + 并发闸门）整段走模型运行时端口
        // ——与 agent 侧 VLM 装配共用同一条链。
        VlmPredictor predictor;
        try {
            predictor = runtimeFactory.vlmPredictorFor(vlmModel);
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        String result = null;
        String error = null;
        try {
            result = predictor.predict(fileBytes, input);
        } catch (RuntimeException e) {
            error = errorText(e);
        }
        String answer = result == null ? "" : result;
        observations.answerCharacters(answer.codePointCount(0, answer.length()));
        return writeResult(startedNanos, requestPreview, result, error, observations);
    }

    // ── ASR ──────────────────────────────────────────────────────────────

    private ResponseEntity<ModelDebugRespVo> debugAsr(ModelDebugTarget model, byte[] fileBytes,
                                       String fileName, long startedNanos,
                                       ModelDebugRequestPreview requestPreview,
                                       ModelDebugObservations.Builder observations) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw BizException.of(ModelCode.DEBUG_AUDIO_REQUIRED, 400);
        }
        try {
            runtimeFactory.getAsrModel(model.id());
        } catch (RuntimeException e) {
            return writeResult(startedNanos, requestPreview, null, errorText(e), observations);
        }
        ModelParameters p = model.parameters();
        // language 不从模型来（恒空），customHeaders 透传
        var config = new AsrTranscriber.AsrConfig(
                p == null ? "" : p.getBaseUrl(), model.name(), p == null ? "" : p.getApiKey(),
                model.id(), "", p == null ? null : p.getCustomHeaders());
        AsrTranscriber.TranscriptionResult result = null;
        String error = null;
        try {
            result = asrTranscriber.transcribe(config, fileBytes, fileName);
        } catch (RuntimeException e) {
            error = errorText(e);
        }
        ModelDebugAsrResponse raw = null;
        if (result != null) {
            observations.textCharacters(
                    result.text() == null ? 0 : result.text().codePointCount(0, result.text().length()));
            observations.segmentCount(result.segments() == null ? 0 : result.segments().size());
            List<ModelDebugAsrResponse.Segment> segments = null;
            if (result.segments() != null) {
                segments = new ArrayList<>(result.segments().size());
                for (var s : result.segments()) {
                    segments.add(new ModelDebugAsrResponse.Segment(s.start(), s.end(), s.text()));
                }
            }
            raw = new ModelDebugAsrResponse(result.text(), segments);
        }
        return writeResult(startedNanos, requestPreview, raw, error, observations);
    }

    // ── 结果整形 ─────────────────────────────────────────────────────────

    /** 结果整形：HTTP 恒 200，裸结果对象（无信封）。 */
    private ResponseEntity<ModelDebugRespVo> writeResult(long startedNanos,
                                                         ModelDebugRequestPreview request,
                                                         Object rawResponse, String error,
                                                         ModelDebugObservations.Builder observations) {
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000;
        return ResponseEntity.ok(ModelAssembler.INSTANCE.toDebugVo(new ModelDebugResult(
                error == null, elapsedMs, error, request, rawResponse, observations.build())));
    }

    /**
     * 请求预览（只含非密字段）：顶层键按字母序输出（确定性）；
     * options 各键仅在显式给出时出现（键序 = 声明序）。
     */
    private ModelDebugRequestPreview requestPreview(ModelDebugTarget model, String input,
                                                    List<String> documents,
                                                    ModelDebugRequestPreview.Options opts,
                                                    String fileName, long fileSize) {
        ModelParameters p = model.parameters();
        List<String> headerNames = null;
        if (p != null && p.getCustomHeaders() != null && !p.getCustomHeaders().isEmpty()) {
            headerNames = new ArrayList<>(new java.util.TreeSet<>(p.getCustomHeaders().keySet()));
        }
        ModelDebugRequestPreview.FileInfo fileInfo = null;
        if (fileName != null && !fileName.isEmpty()) {
            fileInfo = new ModelDebugRequestPreview.FileInfo(fileName, fileSize);
        }
        Map<String, String> extraConfig = null;
        if (p != null && p.getExtraConfig() != null) {
            extraConfig = redactedDebugConfig(p.getExtraConfig());
        }
        ModelDebugRequestPreview.Options options = new ModelDebugRequestPreview.Options(
                opts.systemPrompt(), opts.temperature(), opts.topP(), opts.maxTokens(),
                opts.thinking());
        return new ModelDebugRequestPreview(headerNames, documents, fileInfo, input, extraConfig,
                model.id(), model.name(), model.type(), options,
                p == null || p.getProvider() == null ? "" : p.getProvider(), model.source());
    }

    /** 上传文件名（空名视为未传）。 */
    private static String fileName(MultipartFile file) {
        String name = file == null ? null : file.getOriginalFilename();
        return name == null ? null : LogSanitizer.sanitize(name);
    }

    /** 配置脱敏：空 → null；命中敏感词的值换 [REDACTED]（键序按字母序）。 */
    private static Map<String, String> redactedDebugConfig(Map<String, String> config) {
        if (config == null || config.isEmpty()) {
            return null;
        }
        Map<String, String> out = new TreeMap<>(); // 序列化按键排序
        for (Map.Entry<String, String> e : config.entrySet()) {
            String lower = e.getKey().toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("secret") || lower.contains("token") || lower.contains("password")
                    || lower.contains("api_key") || lower.contains("apikey")
                    || lower.contains("authorization")) {
                out.put(e.getKey(), "[REDACTED]");
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }
}
