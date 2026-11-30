package com.ragagent.knowledge.controller;

import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.kb.KnowledgeBaseResponse;
import com.ragagent.knowledge.dto.HybridSearchRequest;
import com.ragagent.knowledge.dto.kb.CreateKnowledgeBaseRequest;
import com.ragagent.modelruntime.api.SearchResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * open 组的知识库目录入口（MCP 工具的承载面）：
 * {@code GET/POST /api/open/v1/knowledge-bases}、
 * {@code GET/DELETE /api/open/v1/knowledge-bases/{id}}、
 * {@code POST /api/open/v1/knowledge-bases/{id}/hybrid-search}。
 *
 * <p>直接委托 {@link KnowledgeBaseController} 同名方法——同一控制器方法、
 * 同一 Service，不复制装配逻辑。知识域其余端点全部 admin（知识库与文档管理属后台功能）。</p>
 */
@RestController
@RequestMapping("/api/open/v1/knowledge-bases")
@ApiResult
public class KnowledgeBaseOpenController {

    private final KnowledgeBaseController delegate;

    public KnowledgeBaseOpenController(KnowledgeBaseController delegate) {
        this.delegate = delegate;
    }

    @GetMapping
    public ResponseEntity<List<KnowledgeBaseResponse>> listKnowledgeBases() {
        return delegate.listKnowledgeBases(null);
    }

    @PostMapping
    public ResponseEntity<KnowledgeBaseResponse> createKnowledgeBase(
            @Valid @NonNullBody @RequestBody CreateKnowledgeBaseRequest request) {
        return delegate.createKnowledgeBase(request);
    }

    @GetMapping("/{id}")
    public ResponseEntity<KnowledgeBaseResponse> getKnowledgeBase(@PathVariable("id") String id) {
        return delegate.getKnowledgeBase(id);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteKnowledgeBase(
            @PathVariable("id") String id) {
        return delegate.deleteKnowledgeBase(id);
    }

    @PostMapping("/{id}/hybrid-search")
    public ResponseEntity<List<SearchResult>> hybridSearch(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody HybridSearchRequest req) {
        return delegate.hybridSearchPost(id, req, null);
    }
}
