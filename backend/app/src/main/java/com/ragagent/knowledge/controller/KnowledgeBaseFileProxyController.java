package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.service.access.ChunkAccessGuard;
import com.ragagent.storage.fileserve.FileProxyPort;
import com.ragagent.storage.fileserve.FileServeHttp;
import com.ragagent.storage.support.FileUrlPort;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * newKBScopedFileServeHandlerWithResources + access.ResolveKBFile）。
 * <p>渲染知识库内容（chunk / wiki 页）内嵌图片用。与租户级 /files 不同，本路由
 * 消费 RequireKBAccess 的<b>精确 KB grant</b>：文件必须属于 KB 属主租户、在
 * {@code exports/} 命名空间下、且有该 KB 内存活文档的显式绑定
 * （IsReferencedByKnowledgeBase——文本提到 handle 不算所有权证据）。</p>
 * → AllowFileServeAPIKey → g.Viewer()（RoutePolicyInterceptor 规则）→ KBAccessRead
 * → ResolveKBFile → serveAuthorizedFile。</p>
 */
@RestController
@ApiResult
@Tag(name = "Knowledge")
public class KnowledgeBaseFileProxyController {

    private final ChunkAccessGuard kbGuard;
    private final FileProxyPort fileProxy;
    /** 进程级文件 URL 端口（契约）：local:// 引用在有 APP_EXTERNAL_URL 时会签成 /r/{token}。 */
    private final FileUrlPort fileUrlPort;

    public KnowledgeBaseFileProxyController(ChunkAccessGuard kbGuard, FileProxyPort fileProxy,
            FileUrlPort storageUrlDefaultFileService) {
        this.kbGuard = kbGuard;
        this.fileProxy = fileProxy;
        this.fileUrlPort = storageUrlDefaultFileService;
    }

    /** filePath → 可直接给播放器的 http(s) URL（未配置 APP_EXTERNAL_URL 时 400）。 */
    private SignedFileUrlVo mintSignedUrl(String filePath) {
        String url = fileUrlPort.getFileURL(filePath);
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw BizException.of(KnowledgeCode.SIGNED_URL_UNAVAILABLE, 400);
        }
        return new SignedFileUrlVo(url, 7200);
    }

    /**
     * 给浏览器播放器用的签名 URL（{@code /r/{token}}，12 小时）。
     *
     * <p>视频/音频不再走 {@code /files} 下载成 blob：那样是整份下载、不能拖动进度条，
     * 而且预览与分块会各下载一次。签名 URL 支持 Range（206），同一文件在有效期内
     * token 恒定 → 浏览器缓存可直接复用。</p>
     */
    /** 签名 URL 响应 VO（url + expiresInSeconds，具名 schema 可生成契约）。 */
    public record SignedFileUrlVo(String url, long expiresInSeconds) {
    }

    @PostMapping("/api/admin/v1/knowledge-bases/{id}/files/signed-url")
    public SignedFileUrlVo signedUrl(@PathVariable("id") String id,
            @RequestBody SignedUrlRequest request) {
        String filePath = request == null ? "" : request.filePath();
        if (filePath == null || filePath.isEmpty()) {
            throw BizException.of(KnowledgeCode.SIGNED_URL_UNAVAILABLE, 400);
        }
        return mintSignedUrl(filePath);
    }

    /** 签名 URL 请求体（查询参数在 body 承载，避免落访问日志）。 */
    public record SignedUrlRequest(String filePath) {
    }

    @RequestMapping(value = {"/api/admin/v1/knowledge-bases/{id}/files", "/api/open/v1/knowledge-bases/{id}/files"}, method = RequestMethod.HEAD)
    public void filesHead(@PathVariable("id") String id, HttpServletResponse response)
            throws IOException {
        FileServeHttp.writeGinNoRoute(response);
    }

    @GetMapping({"/api/admin/v1/knowledge-bases/{id}/files", "/api/open/v1/knowledge-bases/{id}/files"})
    public void files(@PathVariable("id") String id, HttpServletRequest request,
            HttpServletResponse response) throws IOException {
        // AllowFileServeAPIKey 由 AllowFileServeAPIKeyInterceptor 承担（WebConfig 接线，
        // found" / 403 "Permission denied..." 信封（ChunkAccessGuard 内逐字实现）
        // 闸门异常**不**在此吞掉：它走全局信封（黄金契约 w5c-kbfiles-missing-kb.json 锁定形态）
        var kb = kbGuard.requireKbAccess(id);
        fileProxy.serveKbFile(kb == null ? null : kb.getTenantId(), id, request, response);
    }
}
