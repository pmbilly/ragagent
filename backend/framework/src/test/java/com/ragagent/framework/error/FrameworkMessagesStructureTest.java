package com.ragagent.framework.error;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * i18n 资源结构骨架测试（B0）：约束 framework {@code i18n/messages*.properties} 八件套的
 * 形态——UTF-8 可解析、无重复 key、key 形如 {@code code_<10位数字>}、
 * 各 locale 的 key 集合与默认文件一致（en_US 允许为空=继承默认）、占位符集合一致。
 * 业务 key 在后续批次迁入；本测试只锁结构，不关心具体文案。
 */
class FrameworkMessagesStructureTest {

    private static final String BASE = "i18n/messages";
    private static final List<String> LOCALES = List.of(
            "", "_en_US", "_zh_CN", "_zh_HK", "_es_ES", "_pt_BR", "_ru_RU", "_th_TH");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+\\}");

    @Test
    void bundlesParseAsUtf8WithConsistentKeySets() throws IOException {
        Map<String, Map<String, String>> parsed = new HashMap<>();
        for (String suffix : LOCALES) {
            parsed.put(suffix, parse(BASE + suffix + ".properties"));
        }
        Set<String> defaults = parsed.get("").keySet();
        for (String suffix : LOCALES.subList(1, LOCALES.size())) {
            Set<String> localeKeys = parsed.get(suffix).keySet();
            boolean inheritanceEntry = suffix.equals("_en_US") && localeKeys.isEmpty();
            assertTrue(inheritanceEntry || localeKeys.equals(defaults),
                    () -> BASE + suffix + " key set must match the default bundle: only-in-default="
                            + diff(defaults, localeKeys) + ", only-in-locale=" + diff(localeKeys, defaults));
        }
    }

    @Test
    void placeholdersMatchAcrossLocales() throws IOException {
        Map<String, Map<String, String>> parsed = new HashMap<>();
        for (String suffix : LOCALES) {
            parsed.put(suffix, parse(BASE + suffix + ".properties"));
        }
        Map<String, String> defaults = parsed.get("");
        for (String suffix : LOCALES.subList(1, LOCALES.size())) {
            Map<String, String> locale = parsed.get(suffix);
            for (Map.Entry<String, String> e : defaults.entrySet()) {
                String other = locale.get(e.getKey());
                if (other == null) {
                    continue;
                }
                assertEquals(placeholders(e.getValue()), placeholders(other),
                        () -> BASE + suffix + " placeholder mismatch for " + e.getKey());
            }
        }
    }

    /** 默认文件即 en-US 唯一手写来源：显示 locale 环境不得改变解析（编码只认 UTF-8）。 */
    @Test
    void parsingIsLocaleIndependent() {
        // Properties.load(InputStream) 用 ISO-8859-1，会把非拉丁文案读成乱码；此处钉死 UTF-8 读取路径。
        Locale original = Locale.getDefault();
        try {
            for (String tag : List.of("zh", "ru", "th")) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                assertDoesNotThrow(() -> {
                    try (InputStream in = Thread.currentThread().getContextClassLoader()
                            .getResourceAsStream(BASE + ".properties")) {
                        new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                });
            }
        } finally {
            Locale.setDefault(original);
        }
    }

    private Map<String, String> parse(String resource) throws IOException {
        InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource);
        assertNotNull(in, "missing resource: " + resource);
        Map<String, String> byKey = new HashMap<>();
        // 手工逐行解析而非 Properties.load：Properties 会静默吞掉重复 key，检测不到
        for (String raw : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int eq = line.indexOf('=');
            assertTrue(eq > 0, () -> resource + " has a line without '=': " + raw);
            String key = line.substring(0, eq).strip();
            assertTrue(byKey.putIfAbsent(key, line.substring(eq + 1).strip()) == null,
                    () -> resource + " has duplicate key: " + key);
            assertTrue(key.matches("code_\\d{10}"), () -> resource + " has malformed key: " + key);
        }
        return byKey;
    }

    private Set<String> placeholders(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    private Set<String> diff(Set<String> a, Set<String> b) {
        Set<String> d = new HashSet<>(a);
        d.removeAll(b);
        return d;
    }
}
