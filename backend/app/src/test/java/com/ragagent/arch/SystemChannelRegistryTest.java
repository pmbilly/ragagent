package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 系统通道清单守卫：{@code @IgnoreTenant} 的「类名#方法 + purpose」必须与
 * {@code scripts/baselines/system-channels.json} 逐条一致。
 *
 * <p>新增系统通道必须同时改清单（并在 RLS 批次补真 PG 证据）；漏登记、改了 purpose、
 * 把注解标到非公开方法上都会让本测试变红。</p>
 */
class SystemChannelRegistryTest {

    private static final Path MAIN = Path.of("backend/app/src/main/java");
    private static final Path REGISTRY = Path.of("scripts/baselines/system-channels.json");

    private static final Pattern ANNOTATION = Pattern.compile("@IgnoreTenant\\(purpose = \"([^\"]*)\"\\)");
    private static final Pattern PACKAGE = Pattern.compile("^package ([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern PUBLIC_SIGNATURE =
            Pattern.compile("^    public .*?\\b(\\w+)\\s*\\(");

    @Test
    @DisplayName("注解用途清单与源码逐条一致")
    void registryMatchesSource() throws IOException {
        Map<String, String> declared = scanSource();
        Map<String, String> registered = readRegistry();

        assertThat(declared).as("源码中的系统通道")
                .containsExactlyInAnyOrderEntriesOf(registered);
    }

    private Map<String, String> scanSource() throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String text = Files.readString(file);
                if (!text.contains("@IgnoreTenant")) {
                    continue;
                }
                Matcher pkg = PACKAGE.matcher(text);
                assertThat(pkg.find()).as("%s 缺少 package 声明", file).isTrue();
                String[] lines = text.split("\n", -1);
                for (int i = 0; i < lines.length; i++) {
                    Matcher annotation = ANNOTATION.matcher(lines[i]);
                    if (!annotation.find()) {
                        continue;
                    }
                    String method = nextPublicMethod(lines, i);
                    assertThat(method)
                            .as("%s:%d 的 @IgnoreTenant 只能标在公开方法上（private/自调用不会生效）",
                                    file, i + 1)
                            .isNotNull();
                    String key = pkg.group(1) + "." + file.getFileName().toString()
                            .replace(".java", "") + "#" + method;
                    assertThat(found.put(key, annotation.group(1)))
                            .as("重复声明：%s", key)
                            .isNull();
                }
            }
        }
        return found;
    }

    private static String nextPublicMethod(String[] lines, int annotationIndex) {
        for (int i = annotationIndex + 1; i < Math.min(annotationIndex + 6, lines.length); i++) {
            Matcher signature = PUBLIC_SIGNATURE.matcher(lines[i]);
            if (signature.find()) {
                return signature.group(1);
            }
        }
        return null;
    }

    private Map<String, String> readRegistry() throws IOException {
        JsonNode root = new ObjectMapper().readTree(Files.readString(REGISTRY));
        Map<String, String> registered = new LinkedHashMap<>();
        for (JsonNode channel : root.path("channels")) {
            registered.put(channel.path("method").asText(), channel.path("purpose").asText());
        }
        return registered;
    }
}
