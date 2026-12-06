package com.ragagent.auth.service.account;

import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.domain.User;
import com.ragagent.framework.error.BizException;
import com.ragagent.storage.api.AvatarAssetPort;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 当前用户头像：上传替换 / 清除。
 *
 * <p>图片落存储域的头像目录，{@code users.avatar} 只存公开读 URL
 * （{@code /api/v1/avatars/<随机名>.<ext>}），浏览器可直接渲染；替换或清除时
 * 顺手删掉上一张，避免目录里留无引用文件。</p>
 */
@Service
public class UserAvatarService {

    /** 头像上限：位图足够，避免把个人头像做成大图仓库。 */
    static final int MAX_BYTES = 256 * 1024;
    /** 允许的 MIME → 扩展名；SVG 不在此列（同源直开可执行脚本）。 */
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");
    /** 头像公开读前缀；落库值即该前缀 + 文件名。 */
    public static final String AVATAR_URL_PREFIX = "/api/v1/avatars/";

    private final AvatarAssetPort assets;
    private final UserService users;

    public UserAvatarService(AvatarAssetPort assets, UserService users) {
        this.assets = assets;
        this.users = users;
    }

    /** 上传并替换头像，返回新的头像 URL。 */
    public String replace(MultipartFile file) {
        User user = users.getCurrentUser();
        if (user == null) {
            throw BizException.of(AuthCode.USER_CONTEXT_MISSING, 401);
        }
        validate(file);
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw BizException.of(AuthCode.AVATAR_INVALID, 400);
        }
        String extension = EXTENSIONS.get(normalizeContentType(file.getContentType()));
        String fileName = assets.save(data, extension);
        deletePrevious(user.getAvatar());
        user.setAvatar(AVATAR_URL_PREFIX + fileName);
        users.updateUser(user);
        return user.getAvatar();
    }

    /** 清除头像（幂等），返回空串。 */
    public String clear() {
        User user = users.getCurrentUser();
        if (user == null) {
            throw BizException.of(AuthCode.USER_CONTEXT_MISSING, 401);
        }
        deletePrevious(user.getAvatar());
        if (!user.getAvatar().isEmpty()) {
            user.setAvatar("");
            users.updateUser(user);
        }
        return "";
    }

    private static void validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw BizException.of(AuthCode.AVATAR_INVALID, 400);
        }
        if (!EXTENSIONS.containsKey(normalizeContentType(file.getContentType()))) {
            throw BizException.of(AuthCode.AVATAR_INVALID, 400);
        }
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        String value = semicolon < 0 ? contentType : contentType.substring(0, semicolon);
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private void deletePrevious(String avatar) {
        if (avatar == null || !avatar.startsWith(AVATAR_URL_PREFIX)) {
            return;
        }
        String fileName = avatar.substring(AVATAR_URL_PREFIX.length());
        if (!fileName.isEmpty() && fileName.indexOf('/') < 0) {
            assets.delete(fileName);
        }
    }
}
