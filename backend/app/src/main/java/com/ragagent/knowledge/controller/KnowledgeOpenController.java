package com.ragagent.knowledge.controller;

import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.controller.vo.KnowledgeListRespVo;
import com.ragagent.knowledge.controller.vo.KnowledgeRespVo;
import com.ragagent.knowledge.controller.vo.TaskIdRespVo;
import com.ragagent.knowledge.dto.doc.CreateFromUrlRequest;
import com.ragagent.knowledge.dto.doc.CreateManualRequest;
import com.ragagent.knowledge.dto.doc.UpdateManualRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * open 组的文档入口（API-Key 集成/MCP 工具承载面，rebuild-09）。
 *
 * <p>只暴露矩阵登记的开放能力：文档上传（file/url/manual）、列表、单条读取/删除、
 * 手工文档更新。其余知识域端点全部 admin（知识库与文档管理属后台功能）。
 * 两端直接委托 {@link KnowledgeController} / {@link KnowledgeMaintenanceController}
 * 同名方法——同一控制器方法、同一 Service，不复制装配逻辑。</p>
 */
@RestController
@RequestMapping("/api/open/v1")
@ApiResult
public class KnowledgeOpenController {

    private final KnowledgeController delegate;
    private final KnowledgeMaintenanceController maintenance;

    public KnowledgeOpenController(KnowledgeController delegate,
                                   KnowledgeMaintenanceController maintenance) {
        this.delegate = delegate;
        this.maintenance = maintenance;
    }

    @PostMapping("/knowledge-bases/{id}/knowledge/file")
    public ResponseEntity<KnowledgeRespVo> createFromFile(
            @PathVariable("id") String kbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "fileName", required = false) String fileName,
            @RequestParam(value = "metadata", required = false) String metadataJson,
            @RequestParam(value = "tagIds", required = false) String tagIds,
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "processConfig", required = false) String processConfigJson)
            throws IOException {
        return delegate.createFromFile(kbId, file, fileName, metadataJson, tagIds, channel,
                processConfigJson);
    }

    @PostMapping("/knowledge-bases/{id}/knowledge/url")
    public ResponseEntity<KnowledgeRespVo> createFromUrl(
            @PathVariable("id") String kbId,
            @Valid @NonNullBody @RequestBody CreateFromUrlRequest req) {
        return delegate.createFromUrl(kbId, req);
    }

    @PostMapping("/knowledge-bases/{id}/knowledge/manual")
    public ResponseEntity<KnowledgeRespVo> createManual(
            @PathVariable("id") String kbId,
            @Valid @NonNullBody @RequestBody CreateManualRequest req) {
        return delegate.createManual(kbId, req);
    }

    @GetMapping("/knowledge-bases/{id}/knowledge")
    public ResponseEntity<KnowledgeListRespVo> listKnowledge(
            @PathVariable("id") String kbId,
            @RequestParam(value = "page", defaultValue = "1") long page,
            @RequestParam(value = "pageSize", defaultValue = "20") long pageSize,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "parseStatus", required = false) String parseStatus,
            @RequestParam(value = "fileType", required = false) String fileType,
            @RequestParam(value = "folderPath", required = false) String folderPath) {
        return delegate.listKnowledge(kbId, page, pageSize, keyword, parseStatus, fileType,
                folderPath);
    }

    @GetMapping("/knowledge/{id}")
    public ResponseEntity<KnowledgeRespVo> getKnowledge(@PathVariable("id") String id) {
        return delegate.getKnowledge(id);
    }

    @DeleteMapping("/knowledge/{id}")
    public ResponseEntity<TaskIdRespVo> deleteKnowledge(
            @PathVariable("id") String id) {
        return maintenance.deleteKnowledge(id);
    }

    @PutMapping("/knowledge/manual/{id}")
    public ResponseEntity<KnowledgeRespVo> updateManualKnowledge(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody UpdateManualRequest req) {
        return delegate.updateManualKnowledge(id, req);
    }
}
