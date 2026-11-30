package com.ragagent.model.service;

import com.ragagent.framework.config.AppEnvLookup;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.web.JsonBodies;
import com.ragagent.model.api.ModelCode;
import com.ragagent.model.dto.OllamaDownloadResponse;
import com.ragagent.model.dto.OllamaModelDownloadRequest;
import com.ragagent.model.dto.OllamaModelResponse;
import com.ragagent.model.dto.OllamaModelsCheckRequest;
import com.ragagent.model.dto.OllamaModelsCheckResponse;
import com.ragagent.model.dto.OllamaModelsResponse;
import com.ragagent.model.dto.OllamaStatusResponse;
import com.ragagent.model.dto.OllamaTaskResponse;
import com.ragagent.modelruntime.api.OllamaAdminPort;
import com.ragagent.modelruntime.api.OllamaModelInfo;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * ollama 管理端点用例：status/models/check/download/progress 与拉取任务机制。
 *
 * <p>ollama 管理端点用例在本类；HTTP 注解在 controller 层。</p>
 */
@Service
public final class OllamaManageService {

    private static final Logger log = LoggerFactory.getLogger(OllamaManageService.class);
    private final OllamaAdminPort ollamaService;
    private final OllamaDownloadTaskStore downloadTasks;

    public OllamaManageService(OllamaAdminPort ollamaService, OllamaDownloadTaskStore downloadTasks) {
        this.ollamaService = ollamaService;
        this.downloadTasks = downloadTasks;
    }

    // ── ollama 管理段 ──

    /** GET /models/ollama/status——StartService 失败仍是 200 + available:false。 */
    public OllamaStatusResponse ollamaStatus() {
        // 展示用基址的缺省是 host.docker.internal（与 OllamaService 的
        // localhost:11434 连接缺省刻意不同）
        String envUrl = AppEnvLookup.get("OLLAMA_BASE_URL");
        String baseURL = envUrl == null || envUrl.isEmpty()
                ? "http://host.docker.internal:11434" : envUrl;
        try {
            ollamaService.startService();
        } catch (RuntimeException e) {
            return new OllamaStatusResponse(false, baseURL, null, e.getMessage());
        }
        String version;
        try {
            version = ollamaService.getVersion();
        } catch (RuntimeException e) {
            version = "unknown";
        }
        return new OllamaStatusResponse(ollamaService.isAvailable(), baseURL, version, null);
    }

    /** GET /models/ollama/models——ListModelsDetailed（name/size/digest/modified_at）。 */
    public OllamaModelsResponse ollamaModels() {
        ensureOllamaStarted();
        List<OllamaModelInfo> models;
        try {
            models = ollamaService.listModelsDetailed();
        } catch (RuntimeException e) {
            log.warn("Failed to list Ollama models", e);
            throw BizException.of(ModelCode.OLLAMA_LIST_FAILED, 500);
        }
        List<OllamaModelResponse> rows = new ArrayList<>();
        for (var m : models) {
            // modifiedAt 保持 UTC 输出（Z 后缀），不做服务器本地时区转换
            rows.add(new OllamaModelResponse(m.name(), m.size(), m.digest(),
                    JsonBodies.timeAsIs(m.modifiedAt())));
        }
        return new OllamaModelsResponse(rows);
    }

    /** POST /models/ollama/models/check——逐模型可用性（map 按名字母序）。 */
    public OllamaModelsCheckResponse ollamaModelsCheck(OllamaModelsCheckRequest request) {
        List<String> models = request.models();
        if (models == null || models.isEmpty()) {
            throw BizException.of(ModelCode.FIELD_REQUIRED, 400, "models");
        }
        ensureOllamaStarted();
        Map<String, Boolean> sorted = new TreeMap<>();
        for (String modelName : models) {
            boolean available;
            try {
                available = ollamaService.isModelAvailable(modelName);
            } catch (RuntimeException e) {
                available = false;
            }
            sorted.put(modelName, available);
        }
        return new OllamaModelsCheckResponse(sorted);
    }

    /** POST /models/ollama/models/download——建任务 + 虚拟线程异步拉取。 */
    public OllamaDownloadResponse ollamaModelDownload(OllamaModelDownloadRequest request) {
        String modelName = request.modelName() == null ? "" : request.modelName();
        if (modelName.isEmpty()) {
            throw BizException.of(ModelCode.FIELD_REQUIRED, 400, "modelName");
        }
        ensureOllamaStarted();
        boolean available;
        try {
            available = ollamaService.isModelAvailable(modelName);
        } catch (RuntimeException e) {
            log.warn("Failed to check Ollama model status", e);
            throw BizException.of(ModelCode.OLLAMA_STATUS_FAILED, 500);
        }
        if (available) {
            return new OllamaDownloadResponse(modelName, 100.0, "completed", null, "模型已存在");
        }
        var existing = downloadTasks.findActiveByModel(modelName);
        if (existing != null) {
            // 幂等：已有进行中的任务 → 裸任务对象原样返回
            return new OllamaDownloadResponse(
                    existing.modelName, existing.progress, existing.status, existing.id, null);
        }
        String taskId = UUID.randomUUID().toString();
        downloadTasks.create(taskId, modelName, OffsetDateTime.now());
        Thread.ofVirtual().start(() -> downloadModelAsync(taskId, modelName));
        return new OllamaDownloadResponse(modelName, 0.0, "pending", taskId, "模型下载任务已创建");
    }

    /** GET /models/ollama/download/progress/:taskId——DownloadTask 按 struct 序输出。 */
    public OllamaTaskResponse downloadProgress(String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            throw BizException.of(ModelCode.OLLAMA_TASK_ID_REQUIRED, 400);
        }
        var task = downloadTasks.get(taskId);
        if (task == null) {
            throw BizException.of(ModelCode.OLLAMA_TASK_NOT_FOUND, 404);
        }
        return taskNode(task);
    }

    /** GET /models/ollama/download/tasks——全量任务列表（map 序随机）。 */
    public List<OllamaTaskResponse> downloadTasksList() {
        List<OllamaTaskResponse> tasks = new ArrayList<>();
        for (var task : downloadTasks.list()) {
            tasks.add(taskNode(task));
        }
        return tasks;
    }

    private void ensureOllamaStarted() {
        if (ollamaService.isAvailable()) {
            return;
        }
        try {
            ollamaService.startService();
        } catch (RuntimeException e) {
            log.warn("Ollama service is unavailable", e);
            throw BizException.of(ModelCode.OLLAMA_UNAVAILABLE, 500);
        }
    }

    static OllamaTaskResponse taskNode(OllamaDownloadTaskStore.DownloadTask task) {
        return new OllamaTaskResponse(task.id, task.modelName, task.status, task.progress,
                task.message, JsonBodies.isoTime(task.startTime),
                task.endTime == null ? null : JsonBodies.isoTime(task.endTime));
    }

    /** 异步下载与进度回写。 */
    private void downloadModelAsync(String taskId, String modelName) {
        downloadTasks.updateStatus(taskId, "downloading", 0.0, "开始下载模型", OffsetDateTime.now());
        try {
            pullModelWithProgress(modelName, (progress, message) ->
                    downloadTasks.updateStatus(taskId, "downloading", progress, message,
                            OffsetDateTime.now()));
            downloadTasks.updateStatus(taskId, "completed", 100.0, "下载完成", OffsetDateTime.now());
        } catch (RuntimeException e) {
            downloadTasks.updateStatus(taskId, "failed", 0.0, "下载失败: " + e.getMessage(),
                    OffsetDateTime.now());
        }
    }

    /** 进度回调（progress + message）。 */
    private interface ProgressListener {
        void onProgress(double progress, String message);
    }

    private void pullModelWithProgress(String modelName, ProgressListener listener) {
        ollamaService.startService();
        if (ollamaService.isModelAvailable(modelName)) {
            listener.onProgress(100.0, "模型已存在");
            return;
        }
        ollamaService.pullModel(modelName, progress -> {
            double progressPercent = 0.0;
            String message = "下载中";
            long total = progress.total();
            long completed = progress.completed();
            String status = progress.status();
            if (total > 0 && completed > 0) {
                progressPercent = (double) completed / (double) total * 100;
                message = String.format(Locale.ROOT, "下载中: %.1f%% (%s)", progressPercent, status);
            } else if (!status.isEmpty()) {
                message = status;
            }
            listener.onProgress(progressPercent, message);
        });
    }
}
