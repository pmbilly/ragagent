package com.ragagent.storage.fileserve;

import com.ragagent.storage.api.AvatarAssetPort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 头像文件的本地落地：{@code <LOCAL_STORAGE_BASE_DIR>/avatars/<32 位 hex>.<ext>}。
 *
 * <p>文件名由服务端随机生成，只接受白名单扩展名与固定长度 hex，
 * 因此读取路径既不能穿越目录，也无法枚举他人头像。</p>
 */
@Component
public class LocalAvatarAssetStore implements AvatarAssetPort {

    private static final Pattern FILE_NAME = Pattern.compile("^[0-9a-f]{32}\\.(png|jpg|webp|gif)$");
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "webp", "image/webp",
            "gif", "image/gif");

    @Override
    public String save(byte[] data, String extension) {
        String ext = normalizeExtension(extension);
        String fileName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        Path target = avatarDir().resolve(fileName);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, data, StandardOpenOption.CREATE_NEW);
            return fileName;
        } catch (IOException e) {
            throw new UncheckedIOException("avatar write failed: " + fileName, e);
        }
    }

    @Override
    public Asset read(String fileName) {
        if (!isValidFileName(fileName)) {
            return null;
        }
        Path target = avatarDir().resolve(fileName);
        try {
            if (!Files.isRegularFile(target)) {
                return null;
            }
            String ext = fileName.substring(fileName.lastIndexOf('.') + 1);
            return new Asset(Files.readAllBytes(target), CONTENT_TYPES.get(ext));
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void delete(String fileName) {
        if (!isValidFileName(fileName)) {
            return;
        }
        try {
            Files.deleteIfExists(avatarDir().resolve(fileName));
        } catch (IOException ignored) {
            // 清理失败不影响头像替换：旧文件变成无引用垃圾，不影响新头像可用。
        }
    }

    private static boolean isValidFileName(String fileName) {
        return fileName != null && FILE_NAME.matcher(fileName).matches();
    }

    private static String normalizeExtension(String extension) {
        String ext = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        if (!CONTENT_TYPES.containsKey(ext)) {
            throw new IllegalArgumentException("unsupported avatar extension: " + extension);
        }
        return ext;
    }

    private static Path avatarDir() {
        return Path.of(StoragePaths.localStorageBaseDir(), "avatars");
    }
}
