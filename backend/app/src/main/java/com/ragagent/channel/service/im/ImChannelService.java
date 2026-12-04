package com.ragagent.channel.service.im;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.channel.domain.ChannelWithAgent;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.repository.ImChannelRepository;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.persistence.Ids;
import com.ragagent.framework.security.Hashes;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * IM 渠道 service（CRUD + 渠道行钩子：兜底、session_mode 校验、bot_identity 计算）。
 *
 * <p><b>运行时同步</b>：写操作成功后调 {@code ImChannelLifecycleService.onChannelChanged}——
 * 本实例按库重建运行时（删除/禁用停连接；启用的 WS 长连接重建）+ 跨实例广播
 * （Redis 未接入时后者为空操作）。用 {@link ObjectProvider} 延迟取，
 * 避免 service 层与运行时层的启动顺序耦合。</p>
 *
 * <p>错误族：duplicate_bot 前缀 → 409 + 去前缀原文；
 * 创建/保存钩子校验失败（session_mode）等 → 500 "failed to create/update channel"。</p>
 */
@Service
public class ImChannelService {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final ImChannelRepository repo;
    private final AgentLookup agentLookup;
    private final ObjectProvider<ImChannelLifecycleService> imTurnOrchestrator;

    public ImChannelService(ImChannelRepository repo,
                            AgentLookup agentLookup,
                            ObjectProvider<ImChannelLifecycleService> imTurnOrchestrator) {
        this.repo = repo;
        this.agentLookup = agentLookup;
        this.imTurnOrchestrator = imTurnOrchestrator;
    }

    // ── 钩子 ──

    /** 创建钩子：兜底 + session_mode 校验 + bot_identity。 */
    public void beforeCreate(ImChannelEntity ch) {
        if (ch.getId() == null) {
            ch.setId(Ids.next());
        }
        if (ch.getMode() == null || ch.getMode().isEmpty()) {
            ch.setMode("mattermost".equals(ch.getPlatform()) || "yunzhijia".equals(ch.getPlatform())
                    ? "webhook" : "websocket");
        }
        if (ch.getOutputMode() == null || ch.getOutputMode().isEmpty()) {
            ch.setOutputMode("stream");
        }
        if (ch.getSessionMode() == null || ch.getSessionMode().isEmpty()) {
            ch.setSessionMode("user");
        }
        validateSessionMode(ch);
        ch.setBotIdentity(computeBotIdentity(ch));
    }

    /** 保存钩子。 */
    public void beforeSave(ImChannelEntity ch) {
        if (ch.getSessionMode() == null || ch.getSessionMode().isEmpty()) {
            ch.setSessionMode("user");
        }
        validateSessionMode(ch);
        ch.setBotIdentity(computeBotIdentity(ch));
    }

    private static void validateSessionMode(ImChannelEntity ch) {
        if (!"user".equals(ch.getSessionMode()) && !"thread".equals(ch.getSessionMode())) {
            throw new InvalidSessionModeException(ch.getSessionMode());
        }
    }

    /** 会话模式非法（Create/Update 都翻成 500 固定文案，原文仅日志）。 */
    public static final class InvalidSessionModeException extends RuntimeException {
        public InvalidSessionModeException(String mode) {
            super("invalid session_mode: " + mode);
        }
    }

    /** bot 身份重复；handler 映射为 409，渠道名与 id 作为文案参数。 */
    public static final class DuplicateBotException extends RuntimeException {

        private final String channelName;
        private final String channelId;

        public DuplicateBotException(String channelName, String channelId) {
            super("duplicate bot identity: " + channelName + " (" + channelId + ")");
            this.channelName = channelName;
            this.channelId = channelId;
        }

        /** 已带引号的渠道名（沿用既有转义口径）。 */
        public String channelName() {
            return channelName;
        }

        public String channelId() {
            return channelId;
        }
    }

    /** 删除未命中任何行时抛出；handler 落 500。 */
    public static final class ChannelNotFoundException extends RuntimeException {
        public ChannelNotFoundException() {
            super("channel not found");
        }
    }

    // ── bot_identity ──

    /** 凭据 JSON 的键序无关读取；解析失败 → ""。 */
    public String computeBotIdentity(ImChannelEntity ch) {
        JsonNode creds;
        try {
            creds = MAPPER.readTree(ch.getCredentials() == null ? "" : ch.getCredentials());
        } catch (Exception e) {
            return "";
        }
        if (creds == null || !creds.isObject()) {
            return "";
        }
        switch (ch.getPlatform() == null ? "" : ch.getPlatform()) {
            case "wecom":
                if ("websocket".equals(ch.getMode())) {
                    String botId = text(creds, "bot_id");
                    if (!botId.isEmpty()) {
                        return "wecom:ws:" + botId;
                    }
                } else if ("webhook".equals(ch.getMode())) {
                    String corpId = text(creds, "corp_id");
                    String corpAgentId = text(creds, "corp_agent_id");
                    if (!corpId.isEmpty() && !corpAgentId.isEmpty()) {
                        return "wecom:wh:" + corpId + ":" + corpAgentId;
                    }
                }
                return "";
            case "feishu", "lark":
                String appId = text(creds, "app_id");
                return appId.isEmpty() ? "" : ch.getPlatform() + ":" + appId;
            case "telegram":
                String botToken = text(creds, "bot_token");
                if (!botToken.isEmpty()) {
                    int idx = botToken.indexOf(':');
                    if (idx > 0) {
                        return "telegram:" + botToken.substring(0, idx);
                    }
                    return "telegram:" + botToken;
                }
                return "";
            case "dingtalk":
                String clientId = text(creds, "client_id");
                return clientId.isEmpty() ? "" : "dingtalk:" + clientId;
            case "mattermost":
                String tok = text(creds, "outgoing_token");
                return tok.isEmpty() ? "" : "mattermost:wh:" + tok;
            case "wechat":
                String ilinkBotId = text(creds, "ilink_bot_id");
                return ilinkBotId.isEmpty() ? "" : "wechat:" + ilinkBotId;
            case "qqbot":
                String qqAppId = text(creds, "app_id");
                return qqAppId.isEmpty() ? "" : "qqbot:" + qqAppId;
            case "yunzhijia":
                String sendMsgUrl = text(creds, "send_msg_url");
                if (!sendMsgUrl.isEmpty()) {
                    try {
                        var parsed = java.net.URI.create(sendMsgUrl);
                        String query = parsed.getQuery() == null ? "" : parsed.getQuery();
                        for (String pair : query.split("&")) {
                            int eq = pair.indexOf('=');
                            if (eq > 0 && "yzjtoken".equals(pair.substring(0, eq))) {
                                String token = pair.substring(eq + 1).trim();
                                return "yunzhijia:" + hexSha256(token);
                            }
                        }
                    } catch (IllegalArgumentException e) {
                        return "";
                    }
                }
                return "";
            default:
                return "";
        }
    }

    /** 字符串原样；数字按 %.0f 形态（无小数位）输出；缺失 ""。 */
    private static String text(JsonNode creds, String key) {
        JsonNode v = creds.get(key);
        if (v == null || v.isNull()) {
            return "";
        }
        if (v.isNumber()) {
            return String.format(java.util.Locale.ROOT, "%.0f", v.asDouble());
        }
        return v.isTextual() ? v.asText() : "";
    }

    private static String hexSha256(String input) {
        return Hashes.sha256Hex(input);
    }

    // ── CRUD ──

    /**
     * 创建：重复 bot 检查在前（409），落库前过创建钩子（session_mode
     * 校验失败 → 500），成功后同步运行时（本实例重建 + 跨实例广播）。
     */
    /** 空渠道实体工厂：控制器用 var 持有，不再 import 实体。 */
    public ImChannelEntity newChannel() {
        return new ImChannelEntity();
    }

    public void createChannel(ImChannelEntity channel) {
        checkDuplicateBot(channel, "");
        beforeCreate(channel);
        channel.setCreatedAt(OffsetDateTime.now());
        channel.setUpdatedAt(OffsetDateTime.now());
        repo.insertChannel(channel);
        notifyRuntime(IdCodec.format(channel.getId()));
    }

    /** 更新：重复 bot 检查（排除自身）→ 全量保存（过保存钩子）→ 同步运行时。 */
    public void updateChannel(ImChannelEntity channel) {
        checkDuplicateBot(channel, IdCodec.format(channel.getId()));
        beforeSave(channel);
        channel.setUpdatedAt(OffsetDateTime.now());
        repo.saveChannel(channel);
        notifyRuntime(IdCodec.format(channel.getId()));
    }

    /** update 换绑 agent 的校验段。 */
    public void setChannelAgentId(ImChannelEntity channel, String agentId) {
        String trimmed = agentId == null ? "" : agentId.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("agent_id is required");
        }
        // agent 不存在或 tenant 不匹配 → "agent not found"（仅判数据行，内建 id 未落行不可绑定）
        long tenantId = channel.getTenantId() == null ? 0 : channel.getTenantId();
        if (!agentLookup.hasAgentRow(tenantId, trimmed)) {
            throw new AgentNotFoundException();
        }
        channel.setAgentId(trimmed);
    }

    public static final class AgentNotFoundException extends RuntimeException {
        public AgentNotFoundException() {
            super("agent not found");
        }
    }

    /** 删除：0 行受影响 → ChannelNotFound（handler 落 500）；成功后同步运行时。 */
    public void deleteChannel(String channelId, long tenantId) {
        Long numericId = optionalId(channelId);
        int rows = numericId == null ? 0 : repo.softDelete(numericId, tenantId, OffsetDateTime.now());
        if (rows == 0) {
            throw new ChannelNotFoundException();
        }
        notifyRuntime(IdCodec.format(numericId));
    }

    /** 切换启用：取一行（无行 → handler 500）→ 取反 → 保存 → 同步运行时。 */
    public ImChannelEntity toggleChannel(String channelId, long tenantId) {
        Long numericId = optionalId(channelId);
        ImChannelEntity ch = numericId == null ? null : repo.getByIdAndTenant(numericId, tenantId);
        if (ch == null) {
            throw new ChannelNotFoundException();
        }
        ch.setEnabled(!ch.isEnabled());
        beforeSave(ch);
        ch.setUpdatedAt(OffsetDateTime.now());
        repo.saveChannel(ch);
        notifyRuntime(IdCodec.format(numericId));
        return ch;
    }

    /** 通知运行时（本实例重建 + 广播）；生命周期服务缺席时跳过（不影响 HTTP 响应）。 */
    private void notifyRuntime(String channelId) {
        ImChannelLifecycleService runtime = imTurnOrchestrator.getIfAvailable();
        if (runtime != null && channelId != null && !channelId.isEmpty()) {
            runtime.onChannelChanged(channelId);
        }
    }

    public List<ImChannelEntity> listChannelsByAgent(String agentId, long tenantId) {
        return repo.listByAgent(agentId, tenantId);
    }

    public List<ChannelWithAgent> listChannelsByTenant(long tenantId) {
        List<String> builtinIds = agentLookup.builtinAgentIds();
        Set<String> builtinSet = new HashSet<>(builtinIds);
        List<ChannelWithAgent> out = new ArrayList<>();
        for (ImChannelEntity channel : repo.listByTenant(tenantId)) {
            // 等价旧 LEFT JOIN custom_agents 的可见性：agent 行存在；
            // builtinIds 非空时，内建 agent id 即使未落行也保留。
            boolean rowExists = agentLookup.hasAgentRow(tenantId, channel.getAgentId());
            boolean visible = builtinIds.isEmpty() ? rowExists
                    : rowExists || builtinSet.contains(channel.getAgentId());
            if (!visible) {
                continue;
            }
            ChannelWithAgent row = toChannelWithAgent(channel);
            AgentLookup.AgentView view = agentLookup.view(channel.getAgentId());
            row.setAgentName(view == null ? "" : view.name());
            out.add(row);
        }
        return out;
    }

    private static ChannelWithAgent toChannelWithAgent(ImChannelEntity channel) {
        ChannelWithAgent row = new ChannelWithAgent();
        row.setId(IdCodec.format(channel.getId()));
        row.setTenantId(channel.getTenantId());
        row.setAgentId(channel.getAgentId());
        row.setAgentName("");
        row.setPlatform(channel.getPlatform());
        row.setName(channel.getName());
        row.setEnabled(channel.isEnabled());
        row.setMode(channel.getMode());
        row.setOutputMode(channel.getOutputMode());
        row.setSessionMode(channel.getSessionMode());
        row.setBotIdentity(channel.getBotIdentity());
        row.setCreatedAt(channel.getCreatedAt());
        row.setUpdatedAt(channel.getUpdatedAt());
        return row;
    }

    // ── IM 回调面 ──

    /** 回调通道的三态失败（HTTP 形态由 controller 逐个映射）。 */
    public static final class CallbackChannelNotFoundException extends RuntimeException {
        public CallbackChannelNotFoundException() { super("channel not found"); }
    }

    public static final class CallbackChannelDisabledException extends RuntimeException {
        public CallbackChannelDisabledException() { super("channel is disabled"); }
    }

    public static final class CallbackChannelUnavailableException extends RuntimeException {
        public CallbackChannelUnavailableException() { super("channel not available"); }
    }

    /**
     * 确定性前缀：渠道行缺失（404）→ disabled（503）。适配器工厂 +
     * 平台验签/解析由 {@code ImChannelLifecycleService.adapterFor} 在控制器层判定。
     *
     * <p>IM 平台回调在认证链之前（平台用自身签名校验），请求线程没有租户上下文，
     * 所以走仓储的窄系统通道按 id 反查。</p>
     *
     * @return 渠道行（仅 enabled 且 404/503 检查已过的调用点使用）
     */
    public ImChannelEntity ensureChannelForCallback(String channelId) {
        Long numericId = optionalId(channelId);
        ImChannelEntity fresh = numericId == null ? null : repo.getByIdAny(numericId);
        if (fresh == null) {
            // 记录不存在 → 404 "channel not found"
            throw new CallbackChannelNotFoundException();
        }
        if (!fresh.isEnabled()) {
            throw new CallbackChannelDisabledException();
        }
        // 适配器可用性由 ImTurnOrchestrator.adapterFor 判定（工厂注册 + 运行态）；
        // 未注册平台的渠道由控制器回 503 "channel not available"。
        return fresh;
    }

    /** bot 查重。 */
    public void checkDuplicateBot(ImChannelEntity channel, String excludeId) {
        String botKey = computeBotIdentity(channel);
        if (botKey == null || botKey.isEmpty()) {
            return;
        }
        ImChannelEntity existing = repo.findByBotIdentity(botKey, optionalId(excludeId));
        if (existing == null) {
            return;
        }
        throw new DuplicateBotException(quote(existing.getName()), IdCodec.format(existing.getId()));
    }

    /** 引号内转义：控制字符与引号/反斜杠转义；种子全是可打印 ASCII，直包引号即可。 */
    private static String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public ImChannelEntity getChannelByIdAndTenant(String channelId, long tenantId) {
        Long numericId = optionalId(channelId);
        return numericId == null ? null : repo.getByIdAndTenant(numericId, tenantId);
    }

    /** 外部渠道 ID → bigint；空/非法返回 null（按不存在处理）。 */
    private static Long optionalId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "channelId");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
