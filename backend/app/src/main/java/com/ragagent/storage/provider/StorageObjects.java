package com.ragagent.storage.provider;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 对象存储共用的小助手：
 *
 * <ul>
 *   <li>{@link #safeObjectKey}：对象 key 非空且不含 {@code ..}；</li>
 *   <li>{@link #isActiveBrowserContentExt}：
 *       SVG/HTML/JS/CSS 这类**可执行内容**的扩展名；</li>
 *   <li>{@link #contentTypeByExt}：
 *       主动内容一律降级为 {@code application/octet-stream}（防存储型 XSS），其余按表；</li>
 *   <li>{@link #extensionOf}：扩展名提取（本地后端也用它，故提到这里共用）。</li>
 * </ul>
 */
public final class StorageObjects {

    /** 导出对象名的单调序号（毫秒内兜步进；跨进程靠毫秒段区分）。 */
    private static final AtomicLong EXPORT_SEQ = new AtomicLong();

    /** 主动内容（可执行）扩展名表。 */
    private static final Set<String> ACTIVE_EXTS =
            Set.of(".svg", ".svgz", ".html", ".htm", ".xhtml", ".xml", ".js", ".mjs", ".css");

    private StorageObjects() {
    }

    /**
     * 安全文件名：取 basename——<b>目录部分被丢弃，不是拒绝</b>
     * （所以 {@code "tenant-skills/catalog/x.zip"} 合法，落成 {@code x.zip}——
     * skill 归档与 FAQ 导出依赖这一行为），再拒
     * {@code .}/{@code ..}/含 {@code ..}/超 255。
     */
    public static String safeFileName(String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            throw new IllegalArgumentException("fileName cannot be empty");
        }
        String cleaned = cleanPath(fileName.replace('\\', '/'));
        int slash = cleaned.lastIndexOf('/');
        String base = slash < 0 ? cleaned : cleaned.substring(slash + 1);
        if (base.isEmpty() || base.equals(".") || base.equals("..")) {
            throw new IllegalArgumentException("invalid fileName: path traversal or empty name");
        }
        if (base.contains("..")) {
            throw new IllegalArgumentException("invalid fileName: contains path traversal");
        }
        if (base.length() > 255) {
            throw new IllegalArgumentException("fileName too long");
        }
        return base;
    }

    /** 路径词法规范化（近似语义，非完整实现）：去空段与 {@code .}、解析 {@code ..}。 */
    private static String cleanPath(String path) {
        boolean absolute = path.startsWith("/");
        java.util.ArrayDeque<String> out = new java.util.ArrayDeque<>();
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!out.isEmpty() && !"..".equals(out.peekLast())) {
                    out.removeLast();
                } else if (!absolute) {
                    out.addLast(segment);
                }
                continue;
            }
            out.addLast(segment);
        }
        return (absolute ? "/" : "") + String.join("/", out);
    }

    /** 路径遍历一律拒绝（S3 的 key 允许 {@code /}）。 */
    public static void safeObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isEmpty()) {
            throw new IllegalArgumentException("object key cannot be empty");
        }
        if (objectKey.contains("..")) {
            throw new IllegalArgumentException("object key contains path traversal");
        }
    }

    /**
     * 导出对象名：保留调用方给的基名，追加一次性数字序号与扩展名。
     *
     * <p>所有 provider 共用同一口径：{@code <基名>_<序号><ext>}。基名由调用方负责
     * （媒体走 {@code MediaExportNames}），provider 必须保留它，不能用随机 UUID 覆盖，
     * 否则同一份媒体在 local / 云后端会得到两套地址形态。</p>
     */
    public static String uniqueExportName(String fileName) {
        String safeName = safeFileName(fileName);
        String ext = extensionOf(safeName);
        String base = ext.isEmpty()
                ? safeName : safeName.substring(0, safeName.length() - ext.length());
        long seq = System.currentTimeMillis() * 1_000_000L
                + Math.floorMod(EXPORT_SEQ.incrementAndGet(), 1_000_000L);
        return base + "_" + seq + ext;
    }

    /** 主动内容扩展名判定（见 {@link #ACTIVE_EXTS}）。 */
    public static boolean isActiveBrowserContentExt(String ext) {
        return ACTIVE_EXTS.contains(ext == null ? "" : ext.toLowerCase(Locale.ROOT));
    }

    /** 扩展名 → Content-Type：主动内容 → octet-stream，其余按扩展名表。 */
    public static String contentTypeByExt(String ext) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if (isActiveBrowserContentExt(e)) {
            return "application/octet-stream";
        }
        return switch (e) {
            case ".csv" -> "text/csv; charset=utf-8";
            case ".json" -> "application/json";
            case ".pdf" -> "application/pdf";
            case ".doc" -> "application/msword";
            case ".docx" ->
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case ".xls" -> "application/vnd.ms-excel";
            case ".xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case ".ppt" -> "application/vnd.ms-powerpoint";
            case ".pptx" ->
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case ".txt", ".md", ".log" -> "text/plain; charset=utf-8";
            case ".png" -> "image/png";
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".gif" -> "image/gif";
            case ".webp" -> "image/webp";
            case ".bmp" -> "image/bmp";
            case ".tiff", ".tif" -> "image/tiff";
            case ".ico" -> "image/x-icon";
            case ".mp3" -> "audio/mpeg";
            case ".wav" -> "audio/wav";
            case ".mp4" -> "video/mp4";
            case ".mov" -> "video/quicktime";
            case ".zip" -> "application/zip";
            case ".gz", ".tar.gz" -> "application/gzip";
            case ".tar" -> "application/x-tar";
            case ".7z" -> "application/x-7z-compressed";
            case ".rar" -> "application/vnd.rar";
            default -> "application/octet-stream";
        };
    }

    /** 含点扩展名：最后一个点之后（含点）；点在同级分隔符之前则视为无扩展名。 */
    public static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return dot > slash && dot >= 0 ? name.substring(dot) : "";
    }
}
