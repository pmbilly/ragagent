package com.ragagent.agentengine.api;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;


/**
 * 被 @ 提及的知识库 / 文件 / 标签 / MCP 工具 / skill。
 *
 * <p><b>八个键全部恒输出</b>：未使用的字段
 * 也要输出成空串，不能省略（禁止条件键）。键名＝Java 字段名
 * （{@code kbType}/{@code kbId}/{@code kbName}/{@code serviceId}/{@code skillName}）。</p>
 *
 * <p>⚠️ 它**落两处 jsonb**（{@code messages.mentionedItems} 与
 * {@code sessions.agent_config.mentionedItems}），换键名必须配存量迁移。</p>
 *
 * <p>{@code #fromRawMap} 负责从 steer 事件里 JSON 安全的 map 形态重建本结构
 * （只认 string 类型的值，其余当空串）。</p>
 */
public class MentionedItem {

    private String id = "";

    private String name = "";

    /** "kb" / "file" / "tag" / "mcp" / "skill" */
    private String type = "";

    /** "document" 或 "faq"（仅 kb 类型）。 */
    private String kbType = "";

    /** file / tag 提及所属的父知识库。 */
    private String kbId = "";

    /** 父知识库的显示名。 */
    private String kbName = "";

    /** MCP 工具提及所属的父服务。 */
    private String serviceId = "";

    /** 预加载的 agent skill 名。 */
    private String skillName = "";

    public MentionedItem() {
    }

    /**
     * 从"原始 map 列表"重建（steer 事件 data 里的 {@code mentionedItems} 这类**冻结载荷**：
     * 键名是下划线的线协议形状，不是本实体的字段名）。非 List 输入返回空列表。
     */
    public static List<MentionedItem> fromRawList(Object raw) {
        List<MentionedItem> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (item instanceof RawPayload payload) {
                out.add(payload.toItem());
            } else if (item instanceof MentionedItem mentioned) {
                out.add(mentioned);
            } else if (item instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> cast = (Map<String, Object>) m;
                out.add(fromRawMap(cast));
            }
        }
        return out;
    }

    /**
     * 事件 data 里的冻结载荷形态：8 个键恒输出（未使用写空串）。
     *
     * <p>内存态存本 record（键序＝声明序）；落 Redis/JSON 后读回是 {@code Map}，
     * {@link #fromRawList(Object)} 两种形态都认。</p>
     */
    public record RawPayload(
            String id,
            String name,
            String type,
            String kbType,
            String kbId,
            String kbName,
            String serviceId,
            String skillName) {

        public static RawPayload of(MentionedItem item) {
            return new RawPayload(item.getId(), item.getName(), item.getType(), item.getKbType(),
                    item.getKbId(), item.getKbName(), item.getServiceId(), item.getSkillName());
        }

        public MentionedItem toItem() {
            MentionedItem item = new MentionedItem();
            item.setId(id);
            item.setName(name);
            item.setType(type);
            item.setKbType(kbType);
            item.setKbId(kbId);
            item.setKbName(kbName);
            item.setServiceId(serviceId);
            item.setSkillName(skillName);
            return item;
        }
    }

    /**
     * 从 JSON 解码后的 map 重建（逐字段读取）。
     *
     * <p>键名是**冻结载荷**（steer 事件 data / Redis 事件）的下划线形状——与实体字段名
     * （camelCase）刻意不同，别"顺手统一"。</p>
     *
     * <p>{@code MapString} 只接受 string 类型的值，其余（数字、对象、null）一律当空串——
     * 保留这个宽容行为，别改成 toString。</p>
     */
    public static MentionedItem fromRawMap(Map<String, Object> m) {
        MentionedItem item = new MentionedItem();
        if (m == null) {
            return item;
        }
        item.id = mapString(m, "id");
        item.name = mapString(m, "name");
        item.type = mapString(m, "type");
        item.kbType = mapString(m, "kbType");
        item.kbId = mapString(m, "kbId");
        item.kbName = mapString(m, "kbName");
        item.serviceId = mapString(m, "serviceId");
        item.skillName = mapString(m, "skillName");
        return item;
    }

    /** 非 string 值当空串。 */
    public static String mapString(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof String s ? s : "";
    }

    public String getId() {
        return id;
    }

    public void setId(String v) {
        this.id = v == null ? "" : v;
    }

    public String getName() {
        return name;
    }

    public void setName(String v) {
        this.name = v == null ? "" : v;
    }

    public String getType() {
        return type;
    }

    public void setType(String v) {
        this.type = v == null ? "" : v;
    }

    public String getKbType() {
        return kbType;
    }

    public void setKbType(String v) {
        this.kbType = v == null ? "" : v;
    }

    public String getKbId() {
        return kbId;
    }

    public void setKbId(String v) {
        this.kbId = v == null ? "" : v;
    }

    public String getKbName() {
        return kbName;
    }

    public void setKbName(String v) {
        this.kbName = v == null ? "" : v;
    }

    public String getServiceId() {
        return serviceId;
    }

    public void setServiceId(String v) {
        this.serviceId = v == null ? "" : v;
    }

    public String getSkillName() {
        return skillName;
    }

    public void setSkillName(String v) {
        this.skillName = v == null ? "" : v;
    }
}
