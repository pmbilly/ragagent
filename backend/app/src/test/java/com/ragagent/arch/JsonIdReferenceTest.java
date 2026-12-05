package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentmanagement.service.builtin.BuiltinAgentRegistry;
import com.ragagent.agentmanagement.service.config.AgentTypePresets;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.runtime.MemoryTrace;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * JSON/YAML/外部边界对象 ID 的统一口径守卫。
 *
 * <p>对象 ID 在 JSON 中一律是<b>十进制字符串</b>（空值仍是 {@code ""}）：
 * 不允许 JSON number（前端精度会丢），不允许 UUID/36 位形态。三个例外：
 * 内建 Agent 的 {@code builtin-*} 键、{@code agent_type_presets.yaml} 的预设键、
 * {@code models.code} 稳定自然键（≤64 的任意字符串）。</p>
 *
 * <p>扫描两类来源：</p>
 * <ol>
 *   <li>仓库内 YAML/JSON 资源：内置 Agent/预设、初始化与样例数据集、
 *       {@code deploy/builtin_models.yaml.example}（以及同名的已入库文件）；
 *       builtin_models 的<b>空文档</b>（条目全部注释掉）视为未声明、跳过——
 *       有条目时才受 code 键约束；</li>
 *   <li>代码内默认配置：{@link BuiltinAgentRegistry}、{@link AgentTypePresets} 的输出树，
 *       以及 {@link MemoryTrace} 发给观测端的条目预览。</li>
 * </ol>
 *
 * <p>失败信息同时给出文件/路径与值形态（UUID / 非十进制字符串 / JSON number），
 * 便于直接定位到需要改的那一行。</p>
 */
class JsonIdReferenceTest {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private static final Pattern DECIMAL_STRING = Pattern.compile("[0-9]+");

    private static final Pattern UUID_STRING = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final Pattern BUILTIN_AGENT_ID = Pattern.compile("builtin-[a-z0-9-]+");

    /** 不是对象引用的 id 键：租户列与提示词模板的稳定键。 */
    private static final Set<String> NON_OBJECT_ID_KEYS = Set.of(
            "tenantid", "tenantids", "systempromptid", "contexttemplateid");

    /** 不叫 Id 但值是对象引用数组的配置键。 */
    private static final Set<String> OBJECT_ID_LIST_KEYS = Set.of("knowledgebases", "mcpservices");

    private static final long DEFAULT_TENANT_ID = 10000;

    @Test
    @DisplayName("资源 YAML/JSON 的对象 ID 必须是空串或十进制字符串")
    void resourceObjectIdsAreDecimalStrings() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path file : resourceFiles()) {
            JsonNode root = parse(file);
            String source = SourceRoots.repoRoot().relativize(file).toString();
            if (file.getFileName().toString().equals("builtin_agents.yaml")) {
                scanBuiltinAgents(root, source, problems);
            } else if (file.getFileName().toString().equals("agent_type_presets.yaml")) {
                scanPresets(root, source, problems);
            } else {
                scanGeneric(root, "", source, problems);
            }
        }
        assertThat(problems)
                .as("JSON/YAML 对象 ID 必须是空串或十进制字符串（禁止 UUID / JSON number / 自然键）")
                .isEmpty();
    }

    @Test
    @DisplayName("builtin_models 使用 code 稳定键：≤64、按租户不重复、不再使用 id")
    void builtinModelsUseCanonicalCode() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path file : builtinModelsFiles()) {
            if (Files.isRegularFile(file)) {
                scanBuiltinModels(file, problems);
            }
        }
        assertThat(problems)
                .as("builtin_models 的稳定键是 code（≤64，按 (tenant_id, code) 唯一），不是 id")
                .isEmpty();
    }

    @Test
    @DisplayName("BuiltinAgentRegistry 的默认配置不携带 UUID/数字对象 ID")
    void builtinAgentRegistryDefaultsUseDecimalIds() {
        BuiltinAgentRegistry registry = new BuiltinAgentRegistry();
        assertThat(registry.entryIds()).as("内建 Agent 注册表不能为空").isNotEmpty();
        List<String> problems = new ArrayList<>();
        for (String id : registry.entryIds()) {
            if (!BUILTIN_AGENT_ID.matcher(id).matches()) {
                problems.add("BuiltinAgentRegistry: 内建键 \"" + id + "\" 不是 builtin-* 形态");
            }
            JsonNode built = registry.builtinAgentConfig(id, "zh-CN");
            if (built == null) {
                problems.add("BuiltinAgentRegistry: " + id + " 无配置树");
                continue;
            }
            scanGeneric(built.path("config"), id + ".config", "BuiltinAgentRegistry", problems);
        }
        assertThat(problems)
                .as("内建 Agent 默认配置的对象 ID 必须是空串或十进制字符串")
                .isEmpty();
    }

    @Test
    @DisplayName("AgentTypePresets 的默认配置不携带 UUID/数字对象 ID")
    void agentTypePresetsUseKeyIdsNotUuids() {
        JsonNode presets = new AgentTypePresets().list("zh-CN");
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < presets.size(); i++) {
            JsonNode preset = presets.get(i);
            String id = preset.path("id").asText("");
            if (id.isEmpty() || UUID_STRING.matcher(id).matches()) {
                problems.add("AgentTypePresets: 预设[" + i + "].id=\"" + id + "\" 非法");
            }
            scanGeneric(preset.path("config"), "presets[" + i + "].config",
                    "AgentTypePresets", problems);
        }
        assertThat(problems)
                .as("Agent 类型预设默认配置的对象 ID 必须是空串或十进制字符串")
                .isEmpty();
    }

    @Test
    @DisplayName("MemoryTrace 发给观测端的条目 ID 是十进制字符串而非 JSON number")
    void memoryTraceOutputUsesDecimalStrings() {
        MemoryItem item = new MemoryItem();
        item.setId(42L);
        item.setKind("fact");
        item.setTopic("topic");
        item.setContent("content");

        Map<String, Object> recall = MemoryTrace.summarizeMemoryRecallOutput(Map.of(), List.of(item));
        assertTraceItemId(recall, "recalled_items");
        Map<String, Object> context = MemoryTrace.summarizeRetrievalContextOutput(
                "background", List.of(), List.of(), List.of(item));
        assertTraceItemId(context, "conditioned_items");
    }

    private static void assertTraceItemId(Map<String, Object> output, String key) {
        assertThat(output.get(key)).as("MemoryTrace 输出必须包含 " + key).isInstanceOf(List.class);
        List<?> rows = (List<?>) output.get(key);
        assertThat(rows).as(key + " 必须含一条预览").hasSize(1);
        assertThat(rows.get(0)).isInstanceOf(Map.class);
        Map<?, ?> row = (Map<?, ?>) rows.get(0);
        assertThat(row.get("id"))
                .as("观测载荷里的对象 ID 必须是十进制字符串（JSON number 会在观测端失真）")
                .isInstanceOf(String.class)
                .isEqualTo("42");
    }

    // ── 资源枚举 ──

    private static List<Path> resourceFiles() throws IOException {
        Path root = SourceRoots.repoRoot();
        List<Path> files = new ArrayList<>();
        files.add(root.resolve("backend/app/src/main/resources/agent/management/builtin_agents.yaml"));
        files.add(root.resolve(
                "backend/app/src/main/resources/agent/management/agent_type_presets.yaml"));
        addYamlAndJson(files, root.resolve("backend/app/src/main/resources/initialization"));
        addYamlAndJson(files, root.resolve("backend/app/src/main/resources/dataset"));
        return files;
    }

    private static List<Path> builtinModelsFiles() {
        Path root = SourceRoots.repoRoot();
        return List.of(
                root.resolve("deploy/builtin_models.yaml.example"),
                root.resolve("deploy/builtin_models.yaml"),
                root.resolve("backend/app/src/main/resources/builtin_models.yaml"));
    }

    private static void addYamlAndJson(List<Path> files, Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile)
                    .filter(JsonIdReferenceTest::isYamlOrJson)
                    .sorted()
                    .forEach(files::add);
        }
    }

    private static boolean isYamlOrJson(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".yaml") || name.endsWith(".yml") || name.endsWith(".json");
    }

    private static JsonNode parse(Path file) throws IOException {
        String text = Files.readString(file);
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")) {
            return MAPPER.readTree(text);
        }
        Object raw = new Yaml().load(text);
        return MAPPER.valueToTree(raw);
    }

    // ── Agent / 预设扫描 ──

    private static void scanBuiltinAgents(JsonNode root, String source, List<String> problems) {
        JsonNode agents = root.path("builtinAgents");
        if (!agents.isArray()) {
            problems.add(source + ": builtinAgents 不是数组");
            return;
        }
        for (int i = 0; i < agents.size(); i++) {
            JsonNode agent = agents.get(i);
            String id = agent.path("id").asText("");
            if (!BUILTIN_AGENT_ID.matcher(id).matches()) {
                problems.add(source + ": builtinAgents[" + i + "].id=\"" + id
                        + "\" 不是 builtin-* 键");
            }
            scanGeneric(agent.path("config"), "builtinAgents[" + i + "].config", source, problems);
        }
    }

    private static void scanPresets(JsonNode root, String source, List<String> problems) {
        JsonNode presets = root.path("agentTypePresets");
        if (!presets.isArray()) {
            problems.add(source + ": agentTypePresets 不是数组");
            return;
        }
        for (int i = 0; i < presets.size(); i++) {
            JsonNode preset = presets.get(i);
            String id = preset.path("id").asText("");
            if (id.isEmpty() || UUID_STRING.matcher(id).matches()) {
                problems.add(source + ": agentTypePresets[" + i + "].id=\"" + id + "\" 非法");
            }
            scanGeneric(preset.path("config"), "agentTypePresets[" + i + "].config",
                    source, problems);
        }
    }

    // ── 通用对象 ID 遍历 ──

    private static void scanGeneric(JsonNode node, String path, String source, List<String> problems) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                scanGeneric(node.get(i), path + "[" + i + "]", source, problems);
            }
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = node.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            String childPath = path.isEmpty() ? entry.getKey() : path + "." + entry.getKey();
            if (isObjectIdKey(entry.getKey())) {
                checkIdValue(childPath, entry.getValue(), source, problems);
            } else {
                scanGeneric(entry.getValue(), childPath, source, problems);
            }
        }
    }

    private static boolean isObjectIdKey(String key) {
        String normalized = key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
        if (OBJECT_ID_LIST_KEYS.contains(normalized)) {
            return true;
        }
        if (!normalized.equals("id") && !normalized.endsWith("id") && !normalized.endsWith("ids")) {
            return false;
        }
        return !NON_OBJECT_ID_KEYS.contains(normalized);
    }

    private static void checkIdValue(String path, JsonNode value, String source, List<String> problems) {
        if (value.isArray()) {
            for (int i = 0; i < value.size(); i++) {
                checkIdScalar(path + "[" + i + "]", value.get(i), source, problems);
            }
            return;
        }
        checkIdScalar(path, value, source, problems);
    }

    private static void checkIdScalar(String path, JsonNode value, String source, List<String> problems) {
        if (!value.isTextual()) {
            problems.add(source + ": " + path + "=" + value + " 不是字符串（JSON number/boolean/null）");
            return;
        }
        String id = value.asText();
        if (id.isEmpty() || DECIMAL_STRING.matcher(id).matches()) {
            return;
        }
        String shape = UUID_STRING.matcher(id).matches() ? "UUID" : "非十进制字符串";
        problems.add(source + ": " + path + "=\"" + id + "\" 是 " + shape);
    }

    // ── builtin_models 扫描 ──

    private static void scanBuiltinModels(Path file, List<String> problems) throws IOException {
        Object raw = new Yaml().load(Files.readString(file));
        String source = SourceRoots.repoRoot().relativize(file).toString();
        if (raw == null) {
            // 空文档（条目全部被注释、只剩说明文字）＝未声明任何模型：没有 code 键可查，跳过。
            // 契约不变——一旦文件里出现条目，就必须是 builtin_models 映射 + code 稳定键；
            // 非空但顶层不是映射（如顶裸列表）依旧在下面报错。
            return;
        }
        if (!(raw instanceof Map<?, ?> root)) {
            problems.add(source + ": 顶层不是映射");
            return;
        }
        Object entries = root.get("builtin_models");
        if (!(entries instanceof List<?> list)) {
            problems.add(source + ": 缺少 builtin_models 列表");
            return;
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map<?, ?> entry)) {
                problems.add(source + ": builtin_models[" + i + "] 不是映射");
                continue;
            }
            String prefix = source + ": builtin_models[" + i + "]";
            if (entry.containsKey("id")) {
                problems.add(prefix + " 使用 id；稳定键必须是 code");
            }
            Object rawCode = entry.get("code");
            if (!(rawCode instanceof String code) || code.isEmpty()) {
                problems.add(prefix + " 缺少字符串 code");
                continue;
            }
            if (code.length() > 64) {
                problems.add(prefix + ".code 长度 " + code.length() + " 超过 64");
            }
            long tenantId = numberOrDefault(entry.get("tenant_id"), DEFAULT_TENANT_ID);
            if (!seen.add(tenantId + "\u0000" + code)) {
                problems.add(prefix + " 与同文件前项重复：(tenant_id=" + tenantId
                        + ", code=" + code + ")");
            }
        }
    }

    private static long numberOrDefault(Object value, long fallback) {
        if (value instanceof Number number) {
            long parsed = number.longValue();
            return parsed == 0 ? fallback : parsed;
        }
        return fallback;
    }
}
