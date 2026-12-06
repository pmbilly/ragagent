package com.ragagent.auth.controller.account;

import com.ragagent.auth.controller.vo.AvatarRespVo;
import com.ragagent.auth.service.account.UserAvatarService;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 当前用户的头像维护：{@code POST /me/avatar}（multipart 上传替换，与前端上传封装一致）与
 * {@code DELETE /me/avatar}（清除）。只作用于登录者本人，不做跨用户操作。
 */
@RestController
@ApiResult
@Tag(name = "Auth")
@RequestMapping("/api/admin/v1/auth")
public class MyAvatarController {

    private final UserAvatarService avatars;

    public MyAvatarController(UserAvatarService avatars) {
        this.avatars = avatars;
    }

    @PostMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<AvatarRespVo> upload(@RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(new AvatarRespVo(avatars.replace(file)));
    }

    @DeleteMapping("/me/avatar")
    public ApiResponse<Void> clear() {
        avatars.clear();
        return ApiResponse.ok();
    }
}
