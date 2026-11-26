package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.persistence.TenantFilterGuard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 白名单卫生守卫：每条 {@code ALLOWED_STATEMENTS} 都必须指向真实 Mapper 方法，
 * 且该方法 SQL 仍不带 {@code tenant_id}——否则条目已无意义，应删除。
 */
class TenantFilterGuardWhitelistTest {

    /** MyBatis-Plus BaseMapper 自带方法：接口里没有文本声明。 */
    private static final Set<String> BASE_MAPPER = Set.of(
            "selectById", "selectList", "selectCount", "selectOne", "selectBatchIds",
            "insert", "updateById", "deleteById", "deleteBatchIds", "update", "delete", "exists");

    @Test
    @DisplayName("白名单条目全部有效，且不存在 SQL 已带 tenant_id 的死条目")
    void everyEntryIsLiveAndStillNeeded() throws Exception {
        Path root = sourceRoot();
        List<String> missing = new ArrayList<>();
        List<String> dead = new ArrayList<>();

        for (String id : TenantFilterGuard.ALLOWED_STATEMENTS) {
            int dot = id.lastIndexOf('.');
            String type = id.substring(0, dot);
            String method = id.substring(dot + 1);
            if (BASE_MAPPER.contains(method)) {
                continue;
            }
            Path file = root.resolve(type.replace('.', '/') + ".java");
            if (!Files.exists(file)) {
                missing.add(id);
                continue;
            }
            String text = Files.readString(file);
            Matcher matcher = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(").matcher(text);
            if (!matcher.find()) {
                missing.add(id + " (method)");
                continue;
            }
            int start = matcher.start();
            String before = text.substring(Math.max(0, start - 4000), start);
            int annotation = before.lastIndexOf("@Select");
            if (annotation >= 0) {
                // 只保留 SQL 文本：@Results 的 column 名里会出现 tenant_id，不是谓词
                String sql = before.substring(annotation).split("@Result")[0];
                int where = sql.toUpperCase().lastIndexOf("WHERE");
                // 只看 WHERE 之后的谓词：SELECT 列里的 tenant_id 不构成过滤条件
                if (where >= 0 && sql.substring(where).toLowerCase().contains("tenant_id")) {
                    dead.add(id);
                }
            }
        }

        assertThat(missing).as("白名单条目必须对应真实 Mapper 方法").isEmpty();
        assertThat(dead).as("SQL 已自带 tenant_id 的白名单条目应删除").isEmpty();
    }

    private static Path sourceRoot() {
        for (String candidate : List.of("src/main/java", "backend/app/src/main/java",
                "../app/src/main/java")) {
            Path path = Path.of(candidate);
            if (Files.isDirectory(path.resolve("com/ragagent"))) {
                return path;
            }
        }
        throw new IllegalStateException("找不到 Mapper 源码目录");
    }
}
