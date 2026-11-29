package com.ragagent.knowledge.controller;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.knowledge.controller.vo.ChunkRespVo;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * open 组的分块读写入口（MCP 工具的承载面，rebuild-09）：
 * 列表、按 id 单条读取、单条删除。其余分块端点（修订/回滚/推荐问题）全部 admin。
 *
 * <p>直接委托 {@link ChunkController} 同名方法——同一控制器方法、同一 Service；
 * KB 归属与租户校验仍在原方法内。</p>
 */
@RestController
@RequestMapping("/api/open/v1")
@ApiResult
public class ChunkOpenController {

    private final ChunkController delegate;

    public ChunkOpenController(ChunkController delegate) {
        this.delegate = delegate;
    }

    @GetMapping("/chunks/{knowledgeId}")
    public ResponseEntity<PageResult<ChunkRespVo>> listKnowledgeChunks(
            @PathVariable("knowledgeId") String knowledgeId,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "pageSize", required = false) String pageSize,
            @RequestParam(value = "chunkType", required = false) List<String> chunkType) {
        return delegate.listKnowledgeChunks(knowledgeId, page, pageSize, chunkType);
    }

    @GetMapping("/chunks/by-id/{id}")
    public ResponseEntity<ChunkRespVo> getChunkByIdOnly(@PathVariable("id") String id) {
        return delegate.getChunkByIdOnly(id);
    }

    @DeleteMapping("/chunks/{knowledgeId}/{id}")
    public ApiResponse<Void> deleteChunk(@PathVariable("knowledgeId") String knowledgeId,
            @PathVariable("id") String id) {
        return delegate.deleteChunk(knowledgeId, id);
    }
}
