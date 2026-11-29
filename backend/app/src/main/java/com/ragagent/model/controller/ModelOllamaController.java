package com.ragagent.model.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.model.dto.OllamaDownloadResponse;
import com.ragagent.model.dto.OllamaModelDownloadRequest;
import com.ragagent.model.dto.OllamaModelsCheckRequest;
import com.ragagent.model.dto.OllamaModelsCheckResponse;
import com.ragagent.model.dto.OllamaModelsResponse;
import com.ragagent.model.dto.OllamaStatusResponse;
import com.ragagent.model.dto.OllamaTaskResponse;
import com.ragagent.model.service.OllamaManageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ollama 管理端点（模型域）：状态 / 本地模型 / 检查 / 下载与任务进度。
 *
 * <p>URL 前缀 {@code /api/v1/models/ollama/**} 与所属域一致；初始化向导只保留
 * 未保存表单的连通性预检（见 {@code initialization}）。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/models/ollama", "/api/open/v1/models/ollama"})
@Tag(name = "Model")
public class ModelOllamaController {

    private final OllamaManageService ollamaManage;

    public ModelOllamaController(OllamaManageService ollamaManage) {
        this.ollamaManage = ollamaManage;
    }

    @GetMapping("/status")
    public ResponseEntity<OllamaStatusResponse> ollamaStatus() {
        return ResponseEntity.ok(ollamaManage.ollamaStatus());
    }

    @GetMapping("/models")
    public ResponseEntity<OllamaModelsResponse> ollamaModels() {
        return ResponseEntity.ok(ollamaManage.ollamaModels());
    }

    @PostMapping("/models/check")
    public ResponseEntity<OllamaModelsCheckResponse> ollamaModelsCheck(
            @RequestBody(required = false) OllamaModelsCheckRequest request) {
        requireBody(request);
        return ResponseEntity.ok(ollamaManage.ollamaModelsCheck(request));
    }

    @PostMapping("/models/download")
    public ResponseEntity<OllamaDownloadResponse> ollamaModelDownload(
            @RequestBody(required = false) OllamaModelDownloadRequest request) {
        requireBody(request);
        return ResponseEntity.ok(ollamaManage.ollamaModelDownload(request));
    }

    @GetMapping("/download/progress/{taskId}")
    public ResponseEntity<OllamaTaskResponse> downloadProgress(@PathVariable("taskId") String taskId) {
        return ResponseEntity.ok(ollamaManage.downloadProgress(taskId));
    }

    @GetMapping("/download/tasks")
    public ResponseEntity<List<OllamaTaskResponse>> downloadTasksList() {
        return ResponseEntity.ok(ollamaManage.downloadTasksList());
    }

    private static void requireBody(Object request) {
        if (request == null) {
            throw new BizException(AppError.of(FrameworkCode.JSON_EMPTY_BODY, 400));
        }
    }
}
