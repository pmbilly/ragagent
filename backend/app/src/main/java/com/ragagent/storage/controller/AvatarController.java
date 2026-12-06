package com.ragagent.storage.controller;

import com.ragagent.framework.web.ApiResult;
import com.ragagent.storage.api.AvatarAssetPort;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 头像公开读：{@code GET /api/v1/avatars/{file}}。
 *
 * <p>文件名是 32 位随机 hex，本身即访问凭据，因此无需认证（浏览器图片请求带不了
 * Authorization）；同一文件名内容不变，可长期强缓存。</p>
 */
@RestController
@ApiResult
@Tag(name = "Storage")
public class AvatarController {

    private final AvatarAssetPort assets;

    public AvatarController(AvatarAssetPort assets) {
        this.assets = assets;
    }

    @GetMapping("/api/v1/avatars/{file}")
    public ResponseEntity<byte[]> avatar(@PathVariable("file") String file) {
        AvatarAssetPort.Asset asset = assets.read(file);
        if (asset == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(asset.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .body(asset.data());
    }
}
