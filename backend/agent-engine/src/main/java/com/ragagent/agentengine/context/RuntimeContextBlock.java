package com.ragagent.agentengine.context;

import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.api.SelectedDocumentInfo;
import com.ragagent.agentengine.prompt.AgentPrompts;
import com.ragagent.agentengine.prompt.PinnedMCPServiceInfo;
import com.ragagent.agentengine.skill.PinnedSkillInfo;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 当前轮运行上下文块（current_time / session / 检索范围）与 must_use 注入块。
 */
public final class RuntimeContextBlock {

    private RuntimeContextBlock() {
    }

    public static String indentLines(String s, String indent) {
        if (s.isEmpty()) {
            return "";
        }
        String[] lines = s.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            if (!lines[i].isEmpty()) {
                sb.append(indent).append(lines[i]);
            } else {
                sb.append(lines[i]);
            }
        }
        return sb.toString();
    }

    public static String escapeXMLAttr(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static final DateTimeFormatter LOCAL_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter UTC_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    /**
     * 当前时间：本地时间（带偏移）+ 同一时刻的 UTC。
     *
     * <p>只给日期，模型无法处理“现在 / 半小时后”这类相对时间；只给 UTC，中文用户的
     * “明天下午三点”又会错算掉时差。所以两者都给，并显式标注 UTC。
     * 每次调用现取，不做缓存——同一条消息重放不需要稳定值。</p>
     */
    public static String currentTimeText() {
        ZonedDateTime now = ZonedDateTime.now();
        ZonedDateTime utc = now.withZoneSameInstant(ZoneOffset.UTC);
        return now.format(LOCAL_TIME_FORMAT) + " " + now.getOffset()
                + " (UTC " + utc.format(UTC_TIME_FORMAT) + ")";
    }

    /**
     * 当前轮的元数据块：current_time + session + 本轮生效的检索范围。
     * 注入当前 user 消息、不落历史——回放的用户轮
     * 保持裸 Content，过期的范围快照不会误导追问。
     */
    public static String buildRuntimeContextBlock(String sessionId, List<KnowledgeBaseInfo> kbs,
            List<SelectedDocumentInfo> docs) {
        StringBuilder sb = new StringBuilder();
        sb.append("<runtimeContext scope=\"this_turn\">\n");
        sb.append("  <currentTime>").append(currentTimeText()).append("</currentTime>\n");
        sb.append("  <session>").append(escapeXMLAttr(sessionId)).append("</session>\n");

        if (kbs != null && !kbs.isEmpty()) {
            // 完整绑定 KB 详情（能力 + 近期文档），模型在一处完成检索路由。
            sb.append("  <boundKnowledgeBases>\n");
            sb.append(indentLines(AgentPrompts.formatKnowledgeBaseList(kbs), "    "));
            sb.append("\n  </boundKnowledgeBases>\n");
        }

        if (docs != null && !docs.isEmpty()) {
            sb.append("  <pinnedDocuments scope=\"authoritative_for_this_turn\">\n");
            for (SelectedDocumentInfo d : docs) {
                if (d == null) {
                    continue;
                }
                String title = d.title();
                if (title.isEmpty()) {
                    title = d.fileName();
                }
                if (title.isEmpty()) {
                    title = d.knowledgeId();
                }
                if (!d.fileType().isEmpty()) {
                    sb.append("    <document knowledgeId=\"").append(escapeXMLAttr(d.knowledgeId()))
                            .append("\" title=\"").append(escapeXMLAttr(title))
                            .append("\" fileType=\"").append(escapeXMLAttr(d.fileType()))
                            .append("\" />\n");
                } else {
                    sb.append("    <document knowledgeId=\"").append(escapeXMLAttr(d.knowledgeId()))
                            .append("\" title=\"").append(escapeXMLAttr(title)).append("\" />\n");
                }
            }
            sb.append("  </pinnedDocuments>\n");
        }

        sb.append("</runtimeContext>");
        return sb.toString();
    }

    /** @mention 的短提示（工具名已在 schema 里，此处不列）。 */
    public static String buildMustUseBlock(List<PinnedMCPServiceInfo> mcpServices,
            List<PinnedSkillInfo> skills, List<String> injectedSkillNames) {
        List<String> lines = new ArrayList<>();
        if (mcpServices != null) {
            for (PinnedMCPServiceInfo svc : mcpServices) {
                if (svc == null) {
                    continue;
                }
                if (svc.discoverable() && svc.toolNames() != null && !svc.toolNames().isEmpty()) {
                    lines.add("Use relevant available MCP functions for service @"
                            + sanitizeMustUseField(svc.name()) + " (serverId=\""
                            + sanitizeMustUseField(svc.id()) + "\") before answering. Their descriptions "
                            + "identify the service and original tool names; use "
                            + "discover_mcp_tools if the service needs reconnection or authentication.");
                    continue;
                }
                if (svc.discoverable()) {
                    lines.add("Use discover_mcp_tools(mode=\"list_tools\", serverId=\""
                            + sanitizeMustUseField(svc.id()) + "\") for the selected MCP service @"
                            + sanitizeMustUseField(svc.name()) + ". Describe the required tools, then use "
                            + "the offered functions or call_mcp_tool as available before answering; report "
                            + "connection or authentication failures if the service is unavailable.");
                    continue;
                }
                String prefix = mcpToolNamePrefix(svc);
                if (prefix.isEmpty()) {
                    continue;
                }
                String display = sanitizeMustUseField(svc.name());
                if (display.isEmpty()) {
                    display = sanitizeMustUseField(svc.id());
                }
                lines.add("Must use MCP tools whose names start with " + prefix + " (@" + display
                        + ") to answer the question below.");
            }
        }
        if (skills != null) {
            for (PinnedSkillInfo skill : skills) {
                if (skill == null || skill.name().isEmpty()) {
                    continue;
                }
                String name = sanitizeMustUseField(skill.name());
                if (injectedSkillNames != null && injectedSkillNames.contains(skill.name())) {
                    // 正文已随系统提示词注入 → 直接照做即可，不必再去读一遍
                    lines.add("Apply the instructions of @Skill \"" + name
                            + "\" (provided in <skillInstructions>) to the task below.");
                } else {
                    // 正文未能注入（如技能在提问后被删/改名）→ 保留按需读取作为回退
                    lines.add("Must call read_file(path=\"skill://" + name + "/SKILL.md\") for @Skill \""
                            + name + "\" before answering.");
                }
            }
        }
        if (lines.isEmpty()) {
            return "";
        }
        return "<mustUse>\n" + String.join("\n", lines)
                + "\nThese selections do not replace research into the task's factual content or exclude other "
                + "relevant available sources unless the user explicitly restricts them. Apply selections to the "
                + "relevant parts of the task; an @mention does not authorize unrelated actions. Follow the "
                + "user's current explicit restrictions if they narrow or cancel a selection.\n</mustUse>";
    }

    /** 去换行与尖括号，名字越不出 must_use 块。 */
    public static String sanitizeMustUseField(String s) {
        return s.replace("\n", " ").replace("\r", " ").replace("<", " ").replace(">", " ").trim();
    }

    /**
     * MCP 服务注册工具的公共前缀：工具名是
     * mcp_{service}_{tool}，service slug 自己可能带下划线——取最长公共前缀再缩回最后
     * 一个段边界，而不是在第一个下划线处傻切。
     */
    public static String mcpToolNamePrefix(PinnedMCPServiceInfo svc) {
        if (svc == null || svc.toolNames() == null || svc.toolNames().isEmpty()) {
            return "";
        }
        String head = "mcp_";
        List<String> mcpNames = new ArrayList<>();
        for (String toolName : svc.toolNames()) {
            if (toolName.startsWith(head)) {
                mcpNames.add(toolName);
            }
        }
        if (mcpNames.isEmpty()) {
            return "";
        }
        String prefix = mcpNames.get(0);
        for (String name : mcpNames.subList(1, mcpNames.size())) {
            prefix = commonStringPrefix(prefix, name);
        }
        int idx = prefix.lastIndexOf('_');
        if (idx >= head.length() - 1) {
            prefix = prefix.substring(0, idx + 1);
        }
        if (prefix.length() <= head.length()) {
            return "";
        }
        return prefix;
    }

    public static String commonStringPrefix(String a, String b) {
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return a.substring(0, i);
    }

    public static String firstNonEmptyAgent(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    public static String composeUserTurnContent(List<String> parts) {
        List<String> nonEmpty = new ArrayList<>(parts.size());
        for (String part : parts) {
            if (part != null && !part.trim().isEmpty()) {
                nonEmpty.add(part);
            }
        }
        return String.join("\n\n", nonEmpty);
    }


    /** 结果含 KB 内容、跨轮会过期的工具。 */
}
