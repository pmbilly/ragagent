package com.ragagent.datasource.connector.feishu.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.connector.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * {@code FeishuConfigCodec} / {@code FeishuContentTypeResolver} / {@code FeishuRequestCodec} / {@code FeishuConfig} 纯函数段的语义测试
 * （{@code isSupportedDocType} / {@code sanitizeFileName} / {@code parseFeishuTimestamp} /
 * {@code parseFeishuConfig} / 导出类型映射 / {@code supportedImageExt} /
 * {@code resolveLocation}）。
 *
 * <p>所有"期望值"都是<b>逐字节钉死</b>的既有输出（含边界与防御分支），
 * 改任何一处格式都会被抓住。</p>
 */
class FeishuProtocolCodecsTest {

    @BeforeAll
    static void ssrf() {
        FeishuTestSupport.allowLoopback();
    }

    @AfterAll
    static void restore() {
        FeishuTestSupport.restoreSsrf();
    }

    // ──────────────────────────────────────────────────────────────────
    // Region
    // ──────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Region（region_test.go）")
    class Regions {

        @Test
        void regionsAreDistinct() {
            assertThat(FeishuRegion.FEISHU.connectorType())
                    .isNotEqualTo(FeishuRegion.LARK.connectorType());
            assertThat(FeishuRegion.FEISHU.openBaseUrl())
                    .isNotEqualTo(FeishuRegion.LARK.openBaseUrl());
            assertThat(FeishuRegion.FEISHU.webBaseUrl())
                    .isNotEqualTo(FeishuRegion.LARK.webBaseUrl());
            assertThat(FeishuRegion.FEISHU.connectorType()).isEqualTo("feishu");
            assertThat(FeishuRegion.LARK.connectorType()).isEqualTo("lark");
            assertThat(FeishuRegion.FEISHU_DRIVE.connectorType()).isEqualTo("feishu_drive");
            assertThat(FeishuRegion.LARK_DRIVE.connectorType()).isEqualTo("lark_drive");
        }

        @Test
        void wikiUrlPointsAtTheRightCloud() {
            assertThat(FeishuRegion.FEISHU.wikiUrl("spc123")).isEqualTo("https://feishu.cn/wiki/spc123");
            assertThat(FeishuRegion.LARK.wikiUrl("spc123")).isEqualTo("https://larksuite.com/wiki/spc123");
            // A Lark link must never point at the Feishu host — that was the bug.
            assertThat(FeishuRegion.LARK.wikiUrl("x")).doesNotContain("feishu");
        }

        @Test
        void driveFolderUrl() {
            assertThat(FeishuRegion.FEISHU_DRIVE.driveFolderUrl("fld1"))
                    .isEqualTo("https://feishu.cn/drive/folder/fld1");
            assertThat(FeishuRegion.LARK_DRIVE.driveFolderUrl("fld1"))
                    .isEqualTo("https://larksuite.com/drive/folder/fld1");
        }

        @Test
        void labels() {
            assertThat(FeishuRegion.FEISHU.label()).isEqualTo("Feishu");
            assertThat(FeishuRegion.FEISHU_DRIVE.label()).isEqualTo("FeishuDrive");
            assertThat(FeishuRegion.LARK_DRIVE.label()).isEqualTo("LarkDrive");
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // ParseFeishuConfig
    // ──────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ParseFeishuConfig")
    class ConfigParsing {

        @Test
        void valid() {
            Map<String, Object> creds = new LinkedHashMap<>();
            creds.put("appId", "id1");
            creds.put("appSecret", "sec1");
            creds.put("baseUrl", "https://open.feishu.cn");
            DataSourceConfig ds = new DataSourceConfig();
            ds.setCredentials(creds);

            FeishuConfig cfg = FeishuConfigCodec.parseFeishuConfig(ds, FeishuRegion.FEISHU);
            assertThat(cfg.getAppId()).isEqualTo("id1");
            assertThat(cfg.getAppSecret()).isEqualTo("sec1");
            assertThat(cfg.getBaseUrl()).isEqualTo("https://open.feishu.cn");
        }

        @Test
        void baseUrlDefaultsToRegion() {
            String[][] cases = {
                    {"https://open.feishu.cn", null},
                    {"https://open.larksuite.com", null},
                    {"https://open.larksuite.com", "https://open.larksuite.com"},
                    {"https://open.feishu.cn", "https://open.feishu.cn"},
            };
            FeishuRegion[] regions = {
                    FeishuRegion.FEISHU, FeishuRegion.LARK, FeishuRegion.FEISHU, FeishuRegion.LARK};

            for (int i = 0; i < cases.length; i++) {
                Map<String, Object> creds = new LinkedHashMap<>();
                creds.put("appId", "cli_x");
                creds.put("appSecret", "s");
                if (cases[i][1] != null) {
                    creds.put("baseUrl", cases[i][1]);
                }
                DataSourceConfig ds = new DataSourceConfig();
                ds.setCredentials(creds);
                FeishuConfig cfg = FeishuConfigCodec.parseFeishuConfig(ds, regions[i]);
                assertThat(cfg.resolveBaseUrl()).isEqualTo(cases[i][0]);
            }
        }

        @Test
        void nilConfig() {
            assertThatThrownBy(() -> FeishuConfigCodec.parseFeishuConfig(null, FeishuRegion.FEISHU))
                    .isInstanceOf(ConnectorException.class)
                    .hasMessage("config is nil");
        }

        @Test
        void missingCredentials() {
            Map<String, Object> creds = new LinkedHashMap<>();
            creds.put("appId", "id1"); // 缺 appSecret
            DataSourceConfig ds = new DataSourceConfig();
            ds.setCredentials(creds);

            assertThatThrownBy(() -> FeishuConfigCodec.parseFeishuConfig(ds, FeishuRegion.FEISHU))
                    .isInstanceOf(ConnectorException.class)
                    .hasMessage("feishu appId and appSecret are required");
        }

        @Test
        void nilCredentialsIsRejectedNotNpe() {
            DataSourceConfig ds = new DataSourceConfig();
            assertThatThrownBy(() -> FeishuConfigCodec.parseFeishuConfig(ds, FeishuRegion.LARK))
                    .isInstanceOf(ConnectorException.class)
                    .hasMessage("lark appId and appSecret are required");
        }

        @Test
        @DisplayName("timezone 从 settings 里取，且被 trim（对照 Go 的 strings.TrimSpace）")
        void timezoneFromSettings() {
            Map<String, Object> creds = new LinkedHashMap<>();
            creds.put("appId", "id1");
            creds.put("appSecret", "sec1");
            DataSourceConfig ds = new DataSourceConfig();
            ds.setCredentials(creds);
            ds.setSettings(new LinkedHashMap<>(Map.of("timezone", "  Asia/Shanghai  ")));

            FeishuConfig cfg = FeishuConfigCodec.parseFeishuConfig(ds, FeishuRegion.FEISHU);
            assertThat(cfg.getTimezone()).isEqualTo("Asia/Shanghai");
        }

        @Test
        @DisplayName("settings.timezone 非字符串时忽略（对照 Go 的 type assertion）")
        void timezoneNonStringIgnored() {
            Map<String, Object> creds = new LinkedHashMap<>();
            creds.put("appId", "id1");
            creds.put("appSecret", "sec1");
            DataSourceConfig ds = new DataSourceConfig();
            ds.setCredentials(creds);
            ds.setSettings(new LinkedHashMap<>(Map.of("timezone", 8)));

            FeishuConfig cfg = FeishuConfigCodec.parseFeishuConfig(ds, FeishuRegion.FEISHU);
            assertThat(cfg.getTimezone()).isEmpty();
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // IsSupportedDocType
    // ──────────────────────────────────────────────────────────────────

    @Test
    void isSupportedDocType() {
        assertThat(FeishuConfigCodec.isSupportedDocType("docx")).isTrue();
        assertThat(FeishuConfigCodec.isSupportedDocType("doc")).isTrue();
        assertThat(FeishuConfigCodec.isSupportedDocType("sheet")).isTrue();
        assertThat(FeishuConfigCodec.isSupportedDocType("bitable")).isTrue();
        assertThat(FeishuConfigCodec.isSupportedDocType("file")).isTrue();
        assertThat(FeishuConfigCodec.isSupportedDocType("mindnote")).isFalse();
        assertThat(FeishuConfigCodec.isSupportedDocType("slides")).isFalse();
        assertThat(FeishuConfigCodec.isSupportedDocType("unknown")).isFalse();
        assertThat(FeishuConfigCodec.isSupportedDocType("")).isFalse();
        assertThat(FeishuConfigCodec.isSupportedDocType(null)).isFalse();
    }

    // ──────────────────────────────────────────────────────────────────
    // SanitizeFileName
    // ──────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("SanitizeFileName（期望值是 Go 实录，见任务书约束第 4 条）")
    class Sanitize {

        @Test
        void basicCases() {
            assertThat(FeishuContentTypeResolver.sanitizeFileName("hello")).isEqualTo("hello");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("")).isEqualTo("untitled");
            assertThat(FeishuContentTypeResolver.sanitizeFileName(null)).isEqualTo("untitled");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("a/b\\c:d*e")).isEqualTo("a_b_c_d_e");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("normal file.docx")).isEqualTo("normal file.docx");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("a.b.c.d")).isEqualTo("a.b.c.d");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("trailing.")).isEqualTo("trailing.");
            assertThat(FeishuContentTypeResolver.sanitizeFileName(".hidden")).isEqualTo(".hidden");
            assertThat(FeishuContentTypeResolver.sanitizeFileName("a?b\"c<d>e|f"))
                    .isEqualTo("a_b_c_d_e_f");
        }

        @Test
        @DisplayName("300 个 a → Go 实录就是 200 个 a（无扩展名）")
        void truncatesAscii() {
            String got = FeishuContentTypeResolver.sanitizeFileName("a".repeat(300));
            assertThat(got).isEqualTo("a".repeat(200));
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(200);
        }

        @Test
        @DisplayName("每 3 字节的『测』×100 → Go 实录 198 字节（不劈开码点）")
        void truncatesAtRuneBoundary() {
            String got = FeishuContentTypeResolver.sanitizeFileName("测试".repeat(100));
            assertThat(got).hasSize(66); // 66 * 3 bytes = 198
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(198);
            assertThat(new String(got.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
                    .isEqualTo(got);
            assertThat(got).doesNotContain("�");
        }

        @Test
        @DisplayName("『报告』×150 + \".pdf\" → Go 实录保留 .pdf，总长 199 字节")
        void preservesExtensionOnTruncation() {
            String long_ = "报告".repeat(150) + ".pdf";
            String got = FeishuContentTypeResolver.sanitizeFileName(long_);
            assertThat(got).endsWith(".pdf");
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(199);
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isLessThanOrEqualTo(200);
        }

        @Test
        @DisplayName("『名』×300 + \".tar.gz\" → Go 实录保留最后一段扩展名 .gz，198 字节")
        void extensionIsOnlyTheLastDot() {
            String got = FeishuContentTypeResolver.sanitizeFileName("名".repeat(300) + ".tar.gz");
            assertThat(got).endsWith(".gz");
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(198);
        }

        @Test
        @DisplayName("≈200 字节边界：198+『.pdf』=202 → 裁到 200 并保留 .pdf")
        void justOverTheLimit() {
            String got = FeishuContentTypeResolver.sanitizeFileName("x".repeat(198) + ".pdf");
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(200);
            assertThat(got).endsWith(".pdf");

            String got2 = FeishuContentTypeResolver.sanitizeFileName("x".repeat(197) + ".pdf");
            assertThat(FeishuContentTypeResolver.utf8Length(got2)).isEqualTo(200);
            assertThat(got2).endsWith(".pdf");
        }

        @Test
        @DisplayName("『名』×70 = 210 字节 → Go 实录 198 字节（截断后无残缺码点）")
        void cjkOnly() {
            String got = FeishuContentTypeResolver.sanitizeFileName("名".repeat(70));
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(198);
            assertThat(got).isEqualTo("名".repeat(66));
        }

        @Test
        @DisplayName("病态：扩展名自己就超预算 → 丢掉扩展名（Go 的 ext = \"\" 分支）")
        void pathologicalExtensionDropped() {
            String name = "a" + "." + "b".repeat(250);
            String got = FeishuContentTypeResolver.sanitizeFileName(name);
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isLessThanOrEqualTo(200);
            // ext（251 字节）超预算被丢掉，再对整串裁到 200 字节
            assertThat(got).isEqualTo("a." + "b".repeat(198));
            assertThat(FeishuContentTypeResolver.utf8Length(got)).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("truncateUtf8（Go 实录：『测』×10 截 8 → 2 个『测』；截 9 → 3 个）")
    void truncateUtf8() {
        assertThat(FeishuContentTypeResolver.truncateUtf8("测".repeat(10), 8)).isEqualTo("测测");
        assertThat(FeishuContentTypeResolver.truncateUtf8("测".repeat(10), 9)).isEqualTo("测测测");
        assertThat(FeishuContentTypeResolver.truncateUtf8("abcdef", 3)).isEqualTo("abc");
        assertThat(FeishuContentTypeResolver.truncateUtf8("abc", 10)).isEqualTo("abc");
        assertThat(FeishuContentTypeResolver.truncateUtf8("abc", 0)).isEmpty();
    }

    @Test
    void fileExtMatchesGoFilepathExt() {
        assertThat(FeishuContentTypeResolver.fileExt("a.txt")).isEqualTo(".txt");
        assertThat(FeishuContentTypeResolver.fileExt("a.tar.gz")).isEqualTo(".gz");
        assertThat(FeishuContentTypeResolver.fileExt("noext")).isEmpty();
        assertThat(FeishuContentTypeResolver.fileExt(".hidden")).isEqualTo(".hidden");
        assertThat(FeishuContentTypeResolver.fileExt("trailing.")).isEqualTo(".");
    }

    // ──────────────────────────────────────────────────────────────────
    // ParseFeishuTimestamp
    // ──────────────────────────────────────────────────────────────────

    @Test
    void parseFeishuTimestamp() {
        OffsetDateTime t = FeishuConfigCodec.parseFeishuTimestamp("1711468800");
        assertThat(t).isNotNull();
        assertThat(t.toEpochSecond()).isEqualTo(1711468800L);

        assertThat(FeishuConfigCodec.parseFeishuTimestamp("")).isNull();
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("invalid")).isNull();
        assertThat(FeishuConfigCodec.parseFeishuTimestamp(null)).isNull();
        // "0" 是合法的 epoch，不是零值
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("0")).isNotNull();
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("0").toEpochSecond()).isZero();
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("-5").toEpochSecond()).isEqualTo(-5L);
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("1711468800.5")).isNull();
        assertThat(FeishuConfigCodec.parseFeishuTimestamp("99999999999999999999")).isNull();
    }

    @Test
    void orZeroTimeFallsBackToZeroTimeSentinel() {
        assertThat(FeishuConfigCodec.orZeroTime(null).toInstant())
                .isEqualTo(java.time.Instant.parse("0001-01-01T00:00:00Z"));
        OffsetDateTime t = FeishuConfigCodec.parseFeishuTimestamp("1711468800");
        assertThat(FeishuConfigCodec.orZeroTime(t)).isSameAs(t);
    }

    // ──────────────────────────────────────────────────────────────────
    // 时区解析
    // ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("resolveLocation：空与未知名字都回落固定 GMT+8 (28800s)")
    void resolveLocationFallsBackToGmt8() {
        assertThat(FeishuConfig.resolveLocation("").getRules().getOffset(
                java.time.Instant.parse("2024-04-01T00:00:00Z")).getTotalSeconds())
                .isEqualTo(28800);
        assertThat(FeishuConfig.resolveLocation("Not/AZone").getRules().getOffset(
                java.time.Instant.parse("2024-04-01T00:00:00Z")).getTotalSeconds())
                .isEqualTo(28800);
        assertThat(FeishuConfig.resolveLocation("Asia/Shanghai").getId())
                .isEqualTo("Asia/Shanghai");
        assertThat(FeishuConfig.resolveLocation(null).getId())
                .isEqualTo(ZoneOffset.ofTotalSeconds(28800).getId());
    }

    // ──────────────────────────────────────────────────────────────────
    // 导出类型映射
    // ──────────────────────────────────────────────────────────────────

    @Test
    void objTypeToExportMappings() {
        for (String ot : List.of("docx", "doc", "sheet", "bitable")) {
            assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_FILE_EXTENSION).containsKey(ot);
            assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_TYPE).containsKey(ot);
        }
        for (String ot : List.of("file", "mindnote", "slides")) {
            assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_FILE_EXTENSION).doesNotContainKey(ot);
        }
        assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_FILE_EXTENSION.get("sheet")).isEqualTo("xlsx");
        assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_FILE_EXTENSION.get("doc")).isEqualTo("docx");
        assertThat(FeishuConfig.OBJ_TYPE_TO_EXPORT_TYPE.get("bitable")).isEqualTo("bitable");
    }

    @Test
    void exportFileExtToSuffix() {
        assertThat(FeishuConfig.EXPORT_FILE_EXT_TO_SUFFIX.get(FeishuConfig.EXPORT_TYPE_DOCX))
                .isEqualTo(".docx");
        assertThat(FeishuConfig.EXPORT_FILE_EXT_TO_SUFFIX.get(FeishuConfig.EXPORT_TYPE_XLSX))
                .isEqualTo(".xlsx");
        assertThat(FeishuConfig.EXPORT_FILE_EXT_TO_SUFFIX.get(FeishuConfig.EXPORT_TYPE_PDF))
                .isEqualTo(".pdf");
    }

    // ──────────────────────────────────────────────────────────────────
    // 图片嗅探（覆盖 sniffer 的每一支）
    // ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("SupportedImageExt：png/jpg/gif 通过；webp/文本/空 不通过但仍返回探测到的 content type")
    void supportedImageExt() {
        // 期望值按既有 MIME 嗅探行为逐字钉死
        byte[] png = concat(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
                "rest".getBytes(StandardCharsets.UTF_8));
        assertThat(FeishuContentTypeResolver.supportedImageExt(png).ext()).isEqualTo(".png");
        assertThat(FeishuContentTypeResolver.supportedImageExt(png).contentType()).isEqualTo("image/png");
        assertThat(FeishuContentTypeResolver.supportedImageExt(png).ok()).isTrue();

        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
                0x00, 0x10, 'J', 'F', 'I', 'F'};
        assertThat(FeishuContentTypeResolver.supportedImageExt(jpeg).ext()).isEqualTo(".jpg");
        assertThat(FeishuContentTypeResolver.supportedImageExt(jpeg).contentType()).isEqualTo("image/jpeg");
        assertThat(FeishuContentTypeResolver.supportedImageExt(jpeg).ok()).isTrue();

        byte[] gif = new byte[]{'G', 'I', 'F', '8', '9', 'a', 0x01, 0x00, 0x01, 0x00};
        assertThat(FeishuContentTypeResolver.supportedImageExt(gif).ext()).isEqualTo(".gif");
        assertThat(FeishuContentTypeResolver.supportedImageExt(gif).ok()).isTrue();

        byte[] gif87 = new byte[]{'G', 'I', 'F', '8', '7', 'a', 0x01, 0x00, 0x01, 0x00};
        assertThat(FeishuContentTypeResolver.supportedImageExt(gif87).ext()).isEqualTo(".gif");

        // WEBP 签名按通配模式 "RIFF????WEBPVP" 匹配（中间 4 字节被掩掉）
        byte[] webp = concat(
                new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '},
                new byte[8]);
        assertThat(FeishuContentTypeResolver.supportedImageExt(webp).ok()).isFalse();
        assertThat(FeishuContentTypeResolver.supportedImageExt(webp).ext()).isEmpty();
        assertThat(FeishuContentTypeResolver.supportedImageExt(webp).contentType()).isEqualTo("image/webp");

        byte[] text = "just some plain text, not an image at all".getBytes(StandardCharsets.UTF_8);
        assertThat(FeishuContentTypeResolver.supportedImageExt(text).ok()).isFalse();
        assertThat(FeishuContentTypeResolver.supportedImageExt(text).contentType())
                .isEqualTo("text/plain; charset=utf-8");

        assertThat(FeishuContentTypeResolver.supportedImageExt(new byte[0]).contentType())
                .isEqualTo("text/plain; charset=utf-8");
        assertThat(FeishuContentTypeResolver.supportedImageExt(new byte[]{0x00, 0x01, 0x02}).contentType())
                .isEqualTo("application/octet-stream");
    }

    @Test
    @DisplayName("URL 转义与 Go 的 PathEscape / QueryEscape 同形")
    void urlEscaping() {
        assertThat(FeishuRequestCodec.queryEscape("a b")).isEqualTo("a+b");
        assertThat(FeishuRequestCodec.queryEscape("a/b?c=d&e")).isEqualTo("a%2Fb%3Fc%3Dd%26e");
        assertThat(FeishuRequestCodec.queryEscape("tok-1_2.3~4")).isEqualTo("tok-1_2.3~4");
        assertThat(FeishuRequestCodec.pathEscape("a b")).isEqualTo("a%20b");
        assertThat(FeishuRequestCodec.pathEscape("a/b")).isEqualTo("a%2Fb");
        // path 段转义不处理这几个子分隔符
        assertThat(FeishuRequestCodec.pathEscape("a+b:c=d@e&f$g")).isEqualTo("a+b:c=d@e&f$g");
        assertThat(FeishuRequestCodec.queryEscape("测")).isEqualTo("%E6%B5%8B");
    }

    @Test
    void cutMatchesGoStringsCut() {
        assertThat(FeishuRequestCodec.cut("a:b:c", ":")).containsExactly("a", "b:c");
        assertThat(FeishuRequestCodec.cut("abc", ":")).containsExactly("abc", "");
        assertThat(FeishuRequestCodec.cut(":x", ":")).containsExactly("", "x");
        assertThat(FeishuRequestCodec.cut(null, ":")).containsExactly("", "");
    }

    @Test
    void truncateAppendsEllipsis() {
        assertThat(FeishuRequestCodec.truncate("hello", 3)).isEqualTo("hel...");
        assertThat(FeishuRequestCodec.truncate("hi", 3)).isEqualTo("hi");
        assertThat(FeishuRequestCodec.truncate(null, 3)).isEmpty();
    }

    // ──────────────────────────────────────────────────────────────────
    // fetchTally（summary 串逐字钉死）
    // ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("summary 与 Go 的 %v 同形：by_type=map[mindnote:2 slides:1]（键按字典序）")
    void fetchTallyCountsAndSummary() {
        FetchTally tally = new FetchTally(13);
        tally.fetch();
        tally.fetch();
        tally.fetch();
        tally.skip("mindnote");
        tally.skip("mindnote");
        tally.skip("slides");
        tally.fail();

        assertThat(tally.skipped()).isEqualTo(3);
        String summary = tally.summary();
        assertThat(summary).isEqualTo(
                "discovered=13 fetched=3 failed=1 skipped_unsupported=3 by_type=map[mindnote:2 slides:1]");
        assertThat(summary).contains("discovered=13", "fetched=3", "failed=1",
                "skipped_unsupported=3", "mindnote:2", "slides:1");
    }

    @Test
    void fetchTallyEmptyHasNoSkips() {
        FetchTally tally = new FetchTally(0);
        assertThat(tally.skipped()).isZero();
        assertThat(tally.summary()).isEqualTo(
                "discovered=0 fetched=0 failed=0 skipped_unsupported=0 by_type=map[]");
    }

    @Test
    @DisplayName("by_type 的键序是字典序（Go 的 fmt 对 map 恒排序），与插入顺序无关")
    void fetchTallySummarySortsKeys() {
        FetchTally tally = new FetchTally(2);
        tally.skip("slides");
        tally.skip("mindnote");
        assertThat(tally.summary()).endsWith("by_type=map[mindnote:1 slides:1]");
    }

    // ──────────────────────────────────────────────────────────────────
    // 附件白名单常量
    // ──────────────────────────────────────────────────────────────────

    @Test
    void attachmentWhitelistAndMinSize() {
        assertThat(FeishuContentTypeResolver.MIN_ATTACHMENT_BYTES).isEqualTo(2048);
        for (String ext : List.of(".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
                ".txt", ".md", ".csv")) {
            assertThat(FeishuContentTypeResolver.PARSEABLE_ATTACHMENT_EXTS).containsKey(ext);
        }
        assertThat(FeishuContentTypeResolver.PARSEABLE_ATTACHMENT_EXTS).doesNotContainKey(".png");
        assertThat(FeishuContentTypeResolver.PARSEABLE_ATTACHMENT_EXTS).hasSize(10);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
