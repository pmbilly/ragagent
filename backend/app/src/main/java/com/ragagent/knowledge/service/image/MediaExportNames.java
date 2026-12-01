package com.ragagent.knowledge.service.image;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * 入库媒体的存储基名：{@code <role>-<key>.<ext>}。
 *
 * <p>约束：</p>
 * <ul>
 *   <li>{@code key} 是每次写入新生成的 60 bit Crockford Base32，不由 knowledgeId /
 *       任何业务 ID 派生——地址里出现已知 source ID 会被模型上下文压缩成句柄，
 *       封面会变成 {@code cover-d4_…}，前端请求该地址必 404；</li>
 *   <li>只用 ASCII、不含空格/括号：markdown 链接目标无需 {@code <...>} 包裹；</li>
 *   <li>扩展名保留：前端靠它识别视频播放器，存储 provider 靠它派生 Content-Type；</li>
 *   <li>{@code cover-} 前缀是前端封面识别口径（{@code /cover-/i}），不能改。</li>
 * </ul>
 *
 * <p>原始文件名不参与存储地址，继续留在 {@code ResourceMeta.originalName} 与正文
 * {@code - file:} 行。</p>
 */
public final class MediaExportNames {

    public static final String IMAGE = "image";
    public static final String VIDEO = "video";
    public static final String AUDIO = "audio";
    public static final String COVER = "cover";

    /** Crockford Base32（去除 i/l/o/u，避免人工抄写歧义）。 */
    private static final char[] KEY_ALPHABET =
            "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();

    private static final SecureRandom RANDOM = new SecureRandom();

    private MediaExportNames() {
    }

    /** 存储基名：{@code <role>-<12 位随机键>.<ext>}；扩展名缺失时不带点。 */
    public static String base(String role, String extension) {
        String ext = normalizeExtension(extension);
        return role + "-" + randomKey() + (ext.isEmpty() ? "" : "." + ext);
    }

    /** 从文件名取扩展名（无扩展名 → 空串）。 */
    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
        int dot = fileName.lastIndexOf('.');
        if (dot <= slash || dot == fileName.length() - 1) {
            return "";
        }
        return normalizeExtension(fileName.substring(dot + 1));
    }

    /** 规范化扩展名：小写、去前导点，只接受字母/数字 1..6 位。 */
    public static String normalizeExtension(String extension) {
        String ext = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        while (ext.startsWith(".")) {
            ext = ext.substring(1);
        }
        return ext.matches("[a-z0-9]{1,6}") ? ext : "";
    }

    static String randomKey() {
        long bits = RANDOM.nextLong() & 0x0FFFFFFFFFFFFFFFL; // 60 bit
        char[] out = new char[12];
        for (int i = 0; i < out.length; i++) {
            out[i] = KEY_ALPHABET[(int) ((bits >>> (55 - i * 5)) & 0x1F)];
        }
        return new String(out);
    }
}
