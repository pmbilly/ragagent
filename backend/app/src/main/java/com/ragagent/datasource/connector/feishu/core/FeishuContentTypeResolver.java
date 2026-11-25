package com.ragagent.datasource.connector.feishu.core;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 飞书附件内容类型判定：魔数签名识别、图片扩展名、文件名消毒与截断。
 * 全部静态；自 FeishuSupport 按簇归位。
 */
public final class FeishuContentTypeResolver {

    private FeishuContentTypeResolver() {
    }

    /** 过滤掉装饰性微文件的字节下限。 */
    public static final int MIN_ATTACHMENT_BYTES = 2 * 1024;

    /**
     * 值得作为<b>独立知识条目</b>灌入的附件扩展名；其余文件（图标、装饰图）跳过。
     *
     * <p>键是小写扩展名（含点）。</p>
     */
    public static final Map<String, Boolean> PARSEABLE_ATTACHMENT_EXTS = Map.ofEntries(
            Map.entry(".pdf", true), Map.entry(".doc", true), Map.entry(".docx", true),
            Map.entry(".xls", true), Map.entry(".xlsx", true),
            Map.entry(".ppt", true), Map.entry(".pptx", true),
            Map.entry(".txt", true), Map.entry(".md", true), Map.entry(".csv", true));

    /**
     * 嗅探图片字节，返回 RagAgent 接受的
     * 独立图片知识条目能用的扩展名与 content type（png/jpg/gif ——
     * {@code isValidFileType} 认可的图片集合）。
     *
     * <p>非图片或不支持的格式（webp/bmp…）返回 {@code ok=false}，调用方据此跳过
     * 而不是贴错标签——错误扩展名会在解析阶段失败。<b>即便 ok=false 也返回探测到的
     * content type</b>，好让调用方不用重新嗅一次就能记日志。</p>
     */
    public static ImageExt supportedImageExt(byte[] data) {
        String ct = detectContentType(data);
        return switch (ct) {
            case "image/png" -> new ImageExt(".png", ct, true);
            case "image/jpeg" -> new ImageExt(".jpg", ct, true);
            case "image/gif" -> new ImageExt(".gif", ct, true);
            default -> new ImageExt("", ct, false);
        };
    }

    /**
     * {@code net/http.DetectContentType} 的等价物（只覆盖本项目真实会遇到的签名）。
     *
     * <p>只读前 512 字节。签名表与 {@code net/http} 的嗅探表一致
     * （含 {@code RIFF????WEBPVP} 那个通配模式）；
     * 未命中任何签名时走"文本检查"：出现控制字符即
     * {@code application/octet-stream}，否则 {@code text/plain; charset=utf-8}。</p>
     *
     * <p><b>实现边界</b>：标准嗅探表还容忍标签内部的空白与
     * {@code text/xml} 的部分写法；本实现只做显式前缀匹配，未命中的会落到 text/plain。
     * 该字符串只用于日志，不影响任何分支决策（分支只看 png/jpg/gif）。</p>
     */
    public static String detectContentType(byte[] data) {
        byte[] d = data == null ? new byte[0] : data;
        int n = Math.min(d.length, 512);
        if (n == 0) {
            return "text/plain; charset=utf-8";
        }
        for (Sig sig : EXACT_SIGS) {
            if (hasPrefix(d, n, sig.pattern())) {
                return sig.contentType();
            }
        }
        if (n >= 14 && hasPrefix(d, n, ascii("RIFF")) && matchesAt(d, ascii("WEBPVP"), 8)) {
            return "image/webp";
        }
        String lower = new String(d, 0, n, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        for (String sig : HTML_SIGS) {
            if (lower.startsWith(sig)) {
                return "text/html; charset=utf-8";
            }
        }
        if (lower.startsWith("<?xml ")) {
            return "text/xml; charset=utf-8";
        }
        // 文本检查：任何 <=0x08、0x0B、0x0E..0x1A、0x1C..0x1F 的字节即判为二进制
        for (int i = 0; i < n; i++) {
            int b = d[i] & 0xFF;
            if (b <= 0x08 || b == 0x0B || (b >= 0x0E && b <= 0x1A) || (b >= 0x1C && b <= 0x1F)) {
                return "application/octet-stream";
            }
        }
        return "text/plain; charset=utf-8";
    }

    /** 最后一个 {@code '.'} 起的后缀；没有点则空串。 */
    public static String fileExt(String path) {
        if (path == null) {
            return "";
        }
        int i = path.lastIndexOf('.');
        return i < 0 ? "" : path.substring(i);
    }

    /**
     * 去掉文件名里的非法字符，并在
     * <b>UTF-8 字符边界</b>上截断。
     *
     * <p>按字节裸截会劈开一个多字节码点（中文 3 字节），产出非法 UTF-8。</p>
     *
     * <p><b>扩展名跨越截断被保留</b>：只裁基名，所以
     * {@code "很长的名字….pdf"} 这种超长附件名能保住 {@code ".pdf"}——
     * 下游的文件类型判定就是看扩展名的。</p>
     */
    public static String sanitizeFileName(String name) {
        if (name == null || name.isEmpty()) {
            return "untitled";
        }
        String result = name
                .replace("/", "_").replace("\\", "_").replace(":", "_").replace("*", "_")
                .replace("?", "_").replace("\"", "_").replace("<", "_").replace(">", "_")
                .replace("|", "_");
        final int maxBytes = 200;
        byte[] all = result.getBytes(StandardCharsets.UTF_8);
        if (all.length <= maxBytes) {
            return result;
        }
        String ext = fileExt(result);
        if (utf8Length(ext) >= maxBytes) {
            // 病态输入：扩展名自己就超预算 → 丢掉它
            ext = "";
        }
        // 按字节切掉扩展名那一段。
        // ext 是 result 的后缀，所以按字节回构是安全的。
        String baseStr = new String(all, 0, all.length - utf8Length(ext), StandardCharsets.UTF_8);
        String base = truncateUtf8(baseStr, maxBytes - utf8Length(ext));
        return base + ext;
    }

    /**
     * 把 s 截到至多 {@code maxBytes} <b>字节</b>，
     * 且不劈开多字节码点（硬截之后把尾巴上的残缺码点整段丢掉）。
     */
    public static String truncateUtf8(String s, int maxBytes) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length <= maxBytes) {
            return s;
        }
        if (maxBytes <= 0) {
            return "";
        }
        int end = maxBytes;
        while (end > 0) {
            int start = end - 1;
            while (start > 0 && (b[start] & 0xC0) == 0x80) {
                start--; // 回退到该码点的起始字节
            }
            int c = b[start] & 0xFF;
            int len;
            if (c < 0x80) {
                len = 1;
            } else if (c < 0xC0) {
                len = -1; // 不该出现（上面已回退过），保守丢弃
            } else if (c < 0xE0) {
                len = 2;
            } else if (c < 0xF0) {
                len = 3;
            } else if (c < 0xF8) {
                len = 4;
            } else {
                len = -1; // 非法起始字节 → 丢一个字节
            }
            if (len > 0 && start + len <= end) {
                break;
            }
            end = start;
        }
        return new String(b, 0, end, StandardCharsets.UTF_8);
    }

    /** 字符串的 UTF-8 <b>字节</b>长度。 */
    public static int utf8Length(String s) {
        return s == null ? 0 : s.getBytes(StandardCharsets.UTF_8).length;
    }

    /** 图片嗅探结果：扩展名 + content type + 是否受支持。 */
    public record ImageExt(String ext, String contentType, boolean ok) {
    }

    /** 一条字节签名。 */
    private record Sig(byte[] pattern, String contentType) {
    }

    private static final List<Sig> EXACT_SIGS = List.of(
            new Sig(b(0x00, 0x00, 0x01, 0x00), "image/x-icon"),
            new Sig(b(0x00, 0x00, 0x02, 0x00), "image/x-icon"),
            new Sig(ascii("BM"), "image/bmp"),
            new Sig(ascii("GIF87a"), "image/gif"),
            new Sig(ascii("GIF89a"), "image/gif"),
            new Sig(b(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), "image/png"),
            new Sig(b(0xFF, 0xD8, 0xFF), "image/jpeg"),
            new Sig(ascii("%PDF-"), "application/pdf"),
            new Sig(ascii("%!PS-Adobe-"), "application/postscript"),
            new Sig(b(0x50, 0x4B, 0x03, 0x04), "application/zip"));

    private static final List<String> HTML_SIGS = List.of(
            "<!doctype html", "<html", "<head", "<script", "<iframe", "<h1", "<div", "<font",
            "<table", "<a", "<style", "<title", "<b", "<body", "<br", "<p", "<!--");

    /** 显式转义的字节字面量（源码里不出现裸控制字节）。 */
    private static byte[] b(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static boolean hasPrefix(byte[] d, int n, byte[] sig) {
        if (sig.length > n) {
            return false;
        }
        for (int i = 0; i < sig.length; i++) {
            if (d[i] != sig[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesAt(byte[] d, byte[] sig, int offset) {
        if (offset + sig.length > d.length) {
            return false;
        }
        for (int i = 0; i < sig.length; i++) {
            if (d[offset + i] != sig[i]) {
                return false;
            }
        }
        return true;
    }
}
