package com.ragagent.agentmanagement.api;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * 内建 Agent 的外部键与内部 bigint 主键映射。
 *
 * <p>外部契约里的内建 Agent 键（{@code builtin-quick-answer} 等）保持不变；数据库行
 * （{@code custom_agents.id}）已统一为 bigint，因此给每个内建键分配一个固定的小整数。
 * 自定义 Agent 走雪花 ID，数量级完全不同，不会碰撞。读写路径都经本类转换，
 * JSON 中的内建键仍是字符串。</p>
 */
public final class BuiltinAgentIds {

    private static final Map<String, Long> NUMERIC_IDS = Map.of(
            "builtin-quick-answer", 1L,
            "builtin-smart-reasoning", 2L,
            "builtin-wiki-researcher", 3L,
            "builtin-data-analyst", 4L,
            "builtin-wiki-fixer", 5L,
            "builtin-deep-researcher", 6L,
            "builtin-knowledge-graph-expert", 7L,
            "builtin-document-assistant", 8L);

    private static final Map<Long, String> EXTERNAL_IDS =
            NUMERIC_IDS.entrySet().stream().collect(Collectors.toMap(
                    Map.Entry::getValue, Map.Entry::getKey));

    private BuiltinAgentIds() {
    }

    /** 是否为内建 Agent 键。 */
    public static boolean isBuiltin(String id) {
        return id != null && NUMERIC_IDS.containsKey(id);
    }

    /** 内建键 → 固定 bigint 主键；非内建/未知返回 {@code null}。 */
    public static Long numericId(String builtinId) {
        return builtinId == null ? null : NUMERIC_IDS.get(builtinId);
    }

    /** 固定 bigint 主键 → 内建键；非内建数值返回 {@code null}。 */
    public static String externalId(Long numericId) {
        return numericId == null ? null : EXTERNAL_IDS.get(numericId);
    }
}
