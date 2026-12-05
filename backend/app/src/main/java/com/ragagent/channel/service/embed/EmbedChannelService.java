package com.ragagent.channel.service.embed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.domain.EmbedTokenStore;
import com.ragagent.channel.dto.EmbedPublicConfig;
import com.ragagent.channel.repository.EmbedChannelRepository;
import com.ragagent.channel.support.ChannelAuthModes;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.channel.support.EmbedAuditWrites;
import com.ragagent.channel.support.EmbedChannelValidations;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.channel.support.EmbedTokens;
import com.ragagent.framework.config.DeploymentProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.persistence.Ids;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * embed 渠道 service（含 session token/签名段）。
 *
 * <p>golden 钉死的两个既有落库行为：</p>
 * <ol>
 *   <li><b>create 后 enabled / show_suggested_questions 恒非 false</b>：
 *       请求 enabled:false / show_suggested_questions:false 落库后仍为 true，响应同
 *       （service 层归一）。禁用态只能经 update（全列写）达成；</li>
 *   <li><b>update 不带 allowed_origins 时整列覆写为 JSON "null"</b>，
 *       读回 {@code allowed_origins: null}。</li>
 * </ol>
 */
@Service
public class EmbedChannelService {

    public static final String EMBED_SESSION_MARKER_PREFIX = "embed_channel:";

    public static final String DEFAULT_WIDGET_POSITION = "bottom-right";
    public static final String DEFAULT_HEADER_TITLE_MODE = "channel";
    private static final int DEFAULT_RATE_PER_MINUTE = 30;
    private static final int DEFAULT_RATE_PER_DAY = 10000;
    private static final Set<String> SUPPORTED_LOCALES = Set.of(
            "zh-CN", "zh-HK", "en-US", "ru-RU", "es-ES", "pt-BR", "th-TH");
    private static final Set<String> SUPPORTED_WIDGET_POSITIONS =
            Set.of("bottom-left", "top-right", "top-left", "bottom-right");
    private static final int MAX_LAUNCHER_ICON_BYTES = 200 * 1024;

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final EmbedChannelRepository repo;
    private final AgentLookup agentLookup;
    private final ChunkFaqReadPort knowledgeCatalog;
    private final EmbedTokenStore tokenStore;
    /** 渠道密钥列的加解密收口（webhook 密钥写入加密；SSO 密钥验签视图）。 */
    private final EmbedSecretCodec secretCodec;
    /** 管理面敏感操作（发布令牌轮换 / 登录模式切换）的审计出口。 */
    private final AuditWritePort auditWritePort;
    /** 部署形态（是否生产影响 embed 渠道来源白名单校验）。 */
    private final DeploymentProperties deploymentProperties;

    public EmbedChannelService(EmbedChannelRepository repo,
                               AgentLookup agentLookup,
                               ChunkFaqReadPort knowledgeCatalog,
                               EmbedTokenStore tokenStore,
                               EmbedSecretCodec secretCodec,
                               AuditWritePort auditWritePort,
                               DeploymentProperties deploymentProperties) {
        this.repo = repo;
        this.agentLookup = agentLookup;
        this.knowledgeCatalog = knowledgeCatalog;
        this.tokenStore = tokenStore;
        this.secretCodec = secretCodec;
        this.auditWritePort = auditWritePort;
        this.deploymentProperties = deploymentProperties;
    }

    // ── 规范化 ──

    public static String normalizeWidgetPosition(String position) {
        String trimmed = position == null ? "" : position.trim();
        return SUPPORTED_WIDGET_POSITIONS.contains(trimmed) ? trimmed : DEFAULT_WIDGET_POSITION;
    }

    public static String normalizeHeaderTitleMode(String mode) {
        String trimmed = mode == null ? "" : mode.trim();
        return "session".equals(trimmed) ? "session" : DEFAULT_HEADER_TITLE_MODE;
    }

    /** 不在支持清单里 → 空串。 */
    public static String normalizeDefaultLocale(String locale) {
        String trimmed = locale == null ? "" : locale.trim();
        return SUPPORTED_LOCALES.contains(trimmed) ? trimmed : "";
    }

    // ── 校验（文案固定） ──

    /** allowed_origins 校验；生产判定取部署模式属性。 */
    public void validateAllowedOrigins(List<String> origins) {
        List<String> cleaned = new ArrayList<>();
        if (origins != null) {
            for (String o : origins) {
                String trimmed = o == null ? "" : o.trim();
                if (!trimmed.isEmpty()) {
                    cleaned.add(trimmed);
                }
            }
        }
        if (cleaned.isEmpty()) {
            throw EmbedError.validation(ChannelCode.ALLOWED_ORIGIN_REQUIRED);
        }
        // 生产/开发判定取 RAGAGENT_DEPLOYMENT_MODE
        boolean production = deploymentProperties.isProduction();
        for (String o : cleaned) {
            if ("*".equals(o)) {
                if (production) {
                    throw EmbedError.validation(ChannelCode.WILDCARD_ORIGIN_FORBIDDEN);
                }
                continue;
            }
            String host = o;
            if (o.startsWith("*.")) {
                host = "https://" + o.substring(2);
            }
            if (!isHttpOrigin(host)) {
                throw EmbedError.validation(ChannelCode.ALLOWED_ORIGIN_INVALID, o);
            }
        }
    }

    /** 来源必须是绝对 http/https URL（scheme http/https 且 host 非空）。 */
    private static boolean isHttpOrigin(String raw) {
        java.net.URI u;
        try {
            u = java.net.URI.create(raw);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        return ("http".equals(scheme) || "https".equals(scheme)) && u.getHost() != null;
    }



    // ── agent 归属 ──

    /**
     * agent 归属校验：未知/跨租户 agent 一律归一为 500 "operation failed"
     * （不区分 404/400，golden 钉死）。空 agent_id 同样落 500。
     *
     * <p>读路径在属主域（{@code agentmanagement/api/AgentLookupAdapter}：mapper 查询 + 内建注册表兜底），
     * 本方法只负责 embed 的错误语义。</p>
     */
    public void ensureAgentOwned(long tenantId, String agentId) {
        String id = agentId == null ? "" : agentId.trim();
        if (id.isEmpty() || !agentLookup.isAgentOwned(tenantId, id)) {
            throw EmbedError.operationFailed();
        }
    }

    // ── CRUD ──

    /** 创建渠道：校验归属与图标、生成发布令牌、写入默认值。 */
    public EmbedChannelEntity create(long tenantId, String agentId, EmbedChannelEntity req) {
        String trimmedAgent = agentId == null ? "" : agentId.trim();
        ensureAgentOwned(tenantId, trimmedAgent);
        EmbedChannelValidations.validateLauncherIcon(trim(req.getLauncherIcon()));
        String token = EmbedTokens.generatePublishToken();

        EmbedChannelEntity ch = new EmbedChannelEntity();
        ch.setTenantId(tenantId);
        ch.setAgentId(trimmedAgent.isEmpty() ? "builtin-quick-answer" : trimmedAgent);
        ch.setName(trim(req.getName()));
        ch.setEnabled(req.isEnabled());
        ch.setPublishToken(token);
        ch.setAllowedOrigins(originsColumn(req.getAllowedOrigins(), "[]"));
        ch.setWelcomeMessage(req.getWelcomeMessage());
        ch.setRateLimitPerMinute(req.getRateLimitPerMinute());
        ch.setRateLimitPerDay(req.getRateLimitPerDay());
        ch.setPrimaryColor(trim(req.getPrimaryColor()));
        ch.setPageTitle(trim(req.getPageTitle()));
        ch.setHeaderTitleMode(normalizeHeaderTitleMode(req.getHeaderTitleMode()));
        ChannelAuthModes.requireValid(req.getAuthMode());
        ch.setAuthMode(req.getAuthMode() == null
                ? ChannelAuthModes.ANONYMOUS : ChannelAuthModes.normalized(req.getAuthMode()));
        ch.setShowSuggestedQuestions(req.isShowSuggestedQuestions());
        ch.setShowThinking(req.isShowThinking());
        ch.setWidgetPosition(normalizeWidgetPosition(req.getWidgetPosition()));
        ch.setAllowWebSearch(req.isAllowWebSearch());
        ch.setAllowFileUpload(req.isAllowFileUpload());
        ch.setDefaultLocale(normalizeDefaultLocale(req.getDefaultLocale()));
        ch.setLauncherIcon(trim(req.getLauncherIcon()));
        // create 恒置空 webhook 两列（新建渠道不带 webhook）
        ch.setWebhookUrl("");
        ch.setWebhookSecret("");
        // 身份模式渠道创建时自动生成 SSO 签名密钥（密文落库；明文经 reveal 端点按需取）
        EmbedSsoSecretService.ensureCreateSecret(ch, secretCodec);
        if (ch.getRateLimitPerMinute() <= 0) {
            ch.setRateLimitPerMinute(DEFAULT_RATE_PER_MINUTE);
        }
        if (ch.getRateLimitPerDay() <= 0) {
            ch.setRateLimitPerDay(DEFAULT_RATE_PER_DAY);
        }
        // ⚠️ golden 钉死：default:true 的零值布尔归一为 true——
        // 请求 false 无效，必须走 Update 才能禁用。
        if (!ch.isEnabled()) {
            ch.setEnabled(true);
        }
        if (!ch.isShowSuggestedQuestions()) {
            ch.setShowSuggestedQuestions(true);
        }
        ch.setId(Ids.next());
        ch.setCreatedAt(OffsetDateTime.now());
        ch.setUpdatedAt(OffsetDateTime.now());
        repo.insertChannel(ch);
        return ch;
    }

    /** allowed_origins 列值：空 → 默认空数组文本；否则原样。 */
    private static String originsColumn(String raw, String ifEmpty) {
        return raw == null || raw.isEmpty() ? ifEmpty : raw;
    }

    public List<EmbedChannelEntity> listByAgent(long tenantId, String agentId) {
        String trimmed = agentId == null ? "" : agentId.trim();
        ensureAgentOwned(tenantId, trimmed);
        return repo.listByAgent(tenantId, trimmed);
    }

    public List<EmbedChannelEntity> listByTenant(long tenantId) {
        return repo.listByTenant(tenantId);
    }

    /**
     * 更新渠道。update 字段用 Boolean/String 包装表达可缺省。
     *
     * @param cmd 更新命令；其中 {@code allowedOriginsColumn} 是请求体里 allowed_origins 的
     *            raw JSON 文本（**缺键 = "null"**，整列覆写为 "null" 文本即清空 allowlist；null 表示不改动）
     */
    public EmbedChannelEntity update(long tenantId, String id, UpdateCommand cmd) {
        EmbedChannelEntity ch = getOwned(tenantId, id);
        if (cmd.name != null && !cmd.name.isEmpty()) {
            ch.setName(trim(cmd.name));
        }
        ch.setWelcomeMessage(orEmpty(cmd.welcomeMessage));
        ch.setPrimaryColor(trim(cmd.primaryColor));
        ch.setPageTitle(trim(cmd.pageTitle));
        ch.setHeaderTitleMode(normalizeHeaderTitleMode(cmd.headerTitleMode));
        String previousAuthMode = ch.getAuthMode() == null ? "" : ch.getAuthMode();
        if (cmd.authMode != null) {
            ChannelAuthModes.requireValid(cmd.authMode);
            ch.setAuthMode(ChannelAuthModes.normalized(cmd.authMode));
        }
        if (cmd.showSuggested != null) {
            ch.setShowSuggestedQuestions(cmd.showSuggested);
        }
        if (cmd.showThinking != null) {
            ch.setShowThinking(cmd.showThinking);
        }
        if (cmd.allowWebSearch != null) {
            ch.setAllowWebSearch(cmd.allowWebSearch);
        }
        if (cmd.allowFileUpload != null) {
            ch.setAllowFileUpload(cmd.allowFileUpload);
        }
        if (cmd.defaultLocale != null) {
            ch.setDefaultLocale(normalizeDefaultLocale(cmd.defaultLocale));
        }
        if (cmd.webhookUrl != null) {
            String trimmed = cmd.webhookUrl.trim();
            EmbedChannelValidations.validateWebhookUrl(trimmed);
            ch.setWebhookUrl(trimmed);
        }
        if (cmd.webhookSecret != null) {
            ch.setWebhookSecret(secretCodec.encryptForStorage(cmd.webhookSecret.trim()));
        }
        if (cmd.launcherIcon != null) {
            String trimmed = cmd.launcherIcon.trim();
            EmbedChannelValidations.validateLauncherIcon(trimmed);
            ch.setLauncherIcon(trimmed);
        }
        if (cmd.widgetPosition != null && !cmd.widgetPosition.isEmpty()) {
            ch.setWidgetPosition(normalizeWidgetPosition(cmd.widgetPosition));
        }
        if (cmd.enabled != null) {
            ch.setEnabled(cmd.enabled);
        }
        if (cmd.rateLimitPerMinute > 0) {
            ch.setRateLimitPerMinute(cmd.rateLimitPerMinute);
        }
        if (cmd.rateLimitPerDay > 0) {
            ch.setRateLimitPerDay(cmd.rateLimitPerDay);
        }
        // ⚠️ golden 钉死：AllowedOrigins 列的 null 语义。缺键序列化成
        // "null" → 整列覆写为 null；
        // 显式 [] 会被校验拒成 400（"at least one allowed origin is required"），
        // 所以这里只可能收到 "null"（缺键）或合法数组文本。
        if (cmd.allowedOriginsColumn != null) {
            if (cmd.allowedOriginsColumn.isEmpty()) {
                ch.setAllowedOrigins("[]");
            } else {
                ch.setAllowedOrigins(cmd.allowedOriginsColumn);
            }
        }
        finalizeUpdate(tenantId, ch, cmd, previousAuthMode);
        return ch;
    }

    /** update 的终局段：启用的身份模式必须有签名密钥；登录模式变化写审计。 */
    private void finalizeUpdate(long tenantId, EmbedChannelEntity ch, UpdateCommand cmd,
                                String previousAuthMode) {
        // 历史匿名渠道切到「可升级/必须登录」且尚无 SSO 密钥：与 create 同口径自动生成，
        // 否则管理面没有先轮换再保存的入口（保存即 400 SSO secret is required）。
        EmbedSsoSecretService.ensureCreateSecret(ch, secretCodec);
        EmbedSsoSecretService.requireEnabledSecret(ch);
        String normalizedBefore = ChannelAuthModes.normalize(previousAuthMode);
        String normalizedAfter = ChannelAuthModes.normalize(ch.getAuthMode());
        ch.setUpdatedAt(OffsetDateTime.now());
        repo.saveChannel(ch);
        if (!normalizedBefore.equals(normalizedAfter)) {
            EmbedAuditWrites.adminAction(auditWritePort, tenantId,
                    AuditAction.EMBED_CHANNEL_AUTH_MODE_CHANGED, IdCodec.format(ch.getId()),
                    "{\"from\":\"" + normalizedBefore + "\",\"to\":\"" + normalizedAfter + "\"}");
        }
    }

    /** Update 的入参束。 */
    public static final class UpdateCommand {
        public String name;
        public String welcomeMessage;
        public String primaryColor;
        public String pageTitle;
        public String headerTitleMode;
        public String authMode;
        public String widgetPosition;
        public String agentId;
        public Boolean enabled;
        public Boolean showSuggested;
        public Boolean showThinking;
        public Boolean allowWebSearch;
        public Boolean allowFileUpload;
        public String defaultLocale;
        public String webhookUrl;
        public String webhookSecret;
        public String launcherIcon;
        public int rateLimitPerMinute;
        public int rateLimitPerDay;
        /** 缺键 = "null"（整列覆写语义）；只有 handler 明确传 null 才是"不改动"。 */
        public String allowedOriginsColumn;
    }

    public void delete(long tenantId, String id) {
        EmbedChannelEntity ch = getOwned(tenantId, id);
        repo.softDelete(tenantId, ch.getId(), OffsetDateTime.now());
    }

    /** 轮换发布令牌：当前令牌不保留（页面里的嵌入代码需同步更新），返回新令牌明文一次。 */
    public RotateResult rotateToken(long tenantId, String id) {
        EmbedChannelEntity ch = getOwned(tenantId, id);
        String token = EmbedTokens.generatePublishToken();
        ch.setPublishToken(token);
        ch.setUpdatedAt(OffsetDateTime.now());
        repo.saveChannel(ch);
        EmbedAuditWrites.adminAction(auditWritePort, tenantId, AuditAction.EMBED_CHANNEL_PUBLISH_TOKEN_ROTATED, id, "");
        return new RotateResult(ch, token);
    }

    public record RotateResult(EmbedChannelEntity channel, String token) {}

    public EmbedChannelEntity getOwnedChannel(long tenantId, String id) {
        return getOwned(tenantId, id);
    }

    /** 只按 id 的跨租户只读查询（nginx frame-policy 子请求专用，SQL 自带软删过滤）。 */
    public EmbedChannelEntity findAnyById(String id) {
        return repo.getById(id == null ? null : idOrNull(id.trim()));
    }

    /**
     * 换票验签用的渠道密钥视图（实体里是密文，这里解密出明文两把与旧钥到期时刻）。
     * 公开路径专用：解密失败按未配置处理，不把密钥基础设施问题变成 500。
     */
    public CustomerIdentityToken.SecretView ssoSecretView(EmbedChannelEntity ch) {
        return secretCodec.viewOf(ch);
    }

    /** 校验渠道归属：不存在或跨租户 → 404。 */
    private EmbedChannelEntity getOwned(long tenantId, String id) {
        Long numericId = idOrNull(id);
        EmbedChannelEntity ch = numericId == null ? null : repo.getById(numericId);
        if (ch == null || ch.getTenantId() == null || ch.getTenantId() != tenantId) {
            throw EmbedError.channelNotFound();
        }
        return ch;
    }

    /** 外部渠道 ID → bigint；空/非法返回 null（公开面按不存在处理）。 */
    private static Long idOrNull(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "channelId");
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ── token / 签名 ──

    /** 签发 session token（匿名访客）：无可用 store → 503。 */
    public IssueResult issueSessionToken(String channelId) {
        return issueSessionToken(channelId, null);
    }

    /** 签发 session token：{@code customerId} 为空表示匿名访客；无可用 store → 503。 */
    public IssueResult issueSessionToken(String channelId, String customerId) {
        return issueSessionToken(channelId, customerId, "");
    }

    /**
     * 签发 session token（完整形态）：{@code kind} 仅控制台预览票用
     * （{@code EmbedTokenStore.SessionBinding#KIND_PREVIEW}），换票/identify 一律空。
     */
    public IssueResult issueSessionToken(String channelId, String customerId, String kind) {
        String cid = channelId == null ? "" : channelId.trim();
        if (cid.isEmpty()) {
            throw EmbedError.channelNotFound();
        }
        String token = EmbedTokens.generateSessionToken();
        EmbedTokenStore.SessionBinding binding =
                new EmbedTokenStore.SessionBinding(cid, customerId, kind);
        try {
            tokenStore.put(token, binding, java.time.Duration.ofSeconds(EmbedTokens.SESSION_TTL_SECONDS));
        } catch (RuntimeException e) {
            throw EmbedError.sessionUnavailable();
        }
        return new IssueResult(token, EmbedTokens.SESSION_TTL_SECONDS);
    }

    public record IssueResult(String token, int expiresIn) {}

    /** 解析会话令牌：非 ems_ 前缀 / 键不存在 → null。 */
    public EmbedTokenStore.SessionBinding resolveSessionBinding(String token) {
        String trimmed = token == null ? "" : token.trim();
        if (!EmbedTokens.isSessionToken(trimmed)) {
            return null;
        }
        EmbedTokenStore.SessionBinding binding;
        try {
            binding = tokenStore.get(trimmed);
        } catch (RuntimeException e) {
            throw EmbedError.sessionUnavailable();
        }
        return binding == null || binding.channelId().isEmpty() ? null : binding;
    }

    /** 控制台预览票的绑定（带种类标记：登录模式不锁管理面预览，见 EmbedTokenStore#KIND_PREVIEW）。 */
    public EmbedTokenStore.SessionBinding previewBinding(String channelId) {
        return new EmbedTokenStore.SessionBinding(channelId, "",
                EmbedTokenStore.SessionBinding.KIND_PREVIEW);
    }

    /** 按渠道 id 查启用渠道：未知/禁用 → 401/403。 */
    public EmbedChannelEntity lookupEnabledChannel(String channelId) {
        Long cid = idOrNull(channelId);
        if (cid == null) {
            throw EmbedError.tokenInvalid();
        }
        EmbedChannelEntity ch = repo.getById(cid);
        if (ch == null) {
            throw EmbedError.tokenInvalid();
        }
        if (!ch.isEnabled()) {
            throw EmbedError.channelDisabled();
        }
        return ch;
    }

    /** 渠道 + 令牌双重校验（embed 公开面门禁）。 */
    public EmbedChannelEntity lookupForEmbed(String channelId, String token) {
        String trimmed = token == null ? "" : token.trim();
        if (trimmed.isEmpty()) {
            throw EmbedError.tokenInvalid();
        }
        Long channelKey = idOrNull(channelId);
        if (channelKey == null) {
            throw EmbedError.tokenInvalid();
        }
        EmbedChannelEntity ch = repo.getById(channelKey);
        if (ch == null) {
            throw EmbedError.tokenInvalid();
        }
        if (!ch.isEnabled()) {
            throw EmbedError.channelDisabled();
        }
        if (!constantTimeEquals(nullSafe(ch.getPublishToken()), trimmed)) {
            throw EmbedError.tokenInvalid();
        }
        return ch;
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }

    /** 预览会话：渠道须存在且启用。 */
    public IssueResult issuePreviewSession(long tenantId, String channelId) {
        EmbedChannelEntity ch = getOwned(tenantId, channelId);
        if (!ch.isEnabled()) {
            throw EmbedError.channelDisabled();
        }
        return issueSessionToken(IdCodec.format(ch.getId()), "",
                EmbedTokenStore.SessionBinding.KIND_PREVIEW);
    }

    // ── 公开 config / chunk / 推荐问题 ──

    /** 公开 config：键按声明序输出，零值键省略。 */
    public EmbedPublicConfig publicConfig(EmbedChannelEntity ch) {
        List<String> kbIds = resolveKnowledgeBaseIDs(ch);
        String[] meta = resolveDisplayMeta(ch);
        String displayTitle = meta[0];
        String agentName = meta[1];
        String agentAvatar = meta[2];
        boolean agentWebSearch = false;
        boolean agentImageUpload = false;
        boolean agentStarters = false;
        boolean agentFollowUps = false;
        AgentLookup.AgentView agent = tryAgent(ch.getAgentId());
        if (agent != null) {
            JsonNode cfg = parseConfig(agent);
            agentWebSearch = cfg.path("webSearchEnabled").asBoolean(false);
            agentImageUpload = cfg.path("imageUploadEnabled").asBoolean(false);
            // 两类建议问题各自的智能体开关；渠道开关是总闸，前端按「总闸 && 分闸」门控
            JsonNode suggestions = cfg.path("questionSuggestions");
            agentStarters = suggestions.path("starters").path("enabled").asBoolean(false);
            agentFollowUps = suggestions.path("followUps").path("enabled").asBoolean(false);
        }
        // 键名＝实体字段名（camelCase）；且**全部键恒输出**——
        // 空集合写 []、空串照写，widget 侧不必再猜"这个键这次在不在"。
        return new EmbedPublicConfig(
                IdCodec.format(ch.getId()),
                ch.getName(),
                displayTitle,
                kbIds,
                ch.getAgentId(),
                agentName,
                agentAvatar,
                ch.getWelcomeMessage(),
                ch.getPrimaryColor(),
                ch.getPageTitle(),
                normalizeHeaderTitleMode(ch.getHeaderTitleMode()),
                ChannelAuthModes.normalize(ch.getAuthMode()),
                ch.isShowSuggestedQuestions(),
                ch.isShowThinking(),
                allowedOriginsList(ch),
                normalizeWidgetPosition(ch.getWidgetPosition()),
                ch.isAllowWebSearch(),
                ch.isAllowFileUpload(),
                agentWebSearch,
                agentImageUpload,
                agentStarters,
                agentFollowUps,
                normalizeDefaultLocale(ch.getDefaultLocale()),
                ch.getLauncherIcon() == null ? "" : ch.getLauncherIcon());
    }

    /** 公开分块读取：404 优先、跨租户/不在白名单 → forbidden。 */
    public ChunkRowView embedChunk(EmbedChannelEntity ch, String chunkId) {
        String cid = chunkId == null ? "" : chunkId.trim();
        if (cid.isEmpty()) {
            throw new ChunkNotFoundError();
        }
        ChunkRowView chunk;
        try {
            chunk = knowledgeCatalog.getChunkByIdOnly(cid);
        } catch (RuntimeException e) {
            throw new ChunkNotFoundError();
        }
        if (chunk == null) {
            throw new ChunkNotFoundError();
        }
        if (!chunkAllowedForEmbed(ch, chunk)) {
            throw new ChunkForbiddenError();
        }
        return chunk;
    }

    public static final class ChunkNotFoundError extends RuntimeException {}
    public static final class ChunkForbiddenError extends RuntimeException {}

    /** 分块可见性：无 KB 约束时按 agent 的选择模式放行。 */
    private boolean chunkAllowedForEmbed(EmbedChannelEntity ch, ChunkRowView chunk) {
        if (chunk == null || chunk.getKnowledgeBaseId() == null || chunk.getKnowledgeBaseId().isEmpty()) {
            return false;
        }
        if (ch == null || chunk.getTenantId() == null || ch.getTenantId() == null
                || chunk.getTenantId().longValue() != ch.getTenantId().longValue()) {
            return false;
        }
        List<String> allowedKbs = resolveKnowledgeBaseIDs(ch);
        if (!allowedKbs.isEmpty()) {
            return allowedKbs.contains(chunk.getKnowledgeBaseId());
        }
        AgentLookup.AgentView agent = tryAgent(ch.getAgentId());
        if (agent == null) {
            return false;
        }
        String mode = parseConfig(agent).path("kbSelectionMode").asText("");
        return switch (mode) {
            case "none" -> false;
            case "selected" -> false;
            default -> true;
        };
    }

    /** 推荐问题：委托 agentmanagement 的同语义实现。 */
    public java.util.List<AgentLookup.SuggestedQuestion> suggestedQuestions(EmbedChannelEntity ch, int limit) {
        if (ch == null || !ch.isShowSuggestedQuestions()) {
            return null;
        }
        List<String> kbIds = resolveKnowledgeBaseIDs(ch);
        return agentLookup.suggestedQuestions(ch.getAgentId(), kbIds, limit);
    }

    /** 展示标题与 agent 元信息：pageTitle → 名称 → 空串。 */
    private String[] resolveDisplayMeta(EmbedChannelEntity ch) {
        String displayTitle = "";
        String pageTitle = trim(ch.getPageTitle());
        if (!pageTitle.isEmpty()) {
            displayTitle = pageTitle;
        } else {
            String name = trim(ch.getName());
            if (!name.isEmpty()) {
                displayTitle = name;
            }
        }
        String agentName = "";
        String agentAvatar = "";
        AgentLookup.AgentView agent = tryAgent(ch.getAgentId());
        if (agent != null) {
            agentName = trim(agent.name());
            agentAvatar = trim(agent.avatar());
            if (displayTitle.isEmpty() && !agentName.isEmpty()) {
                displayTitle = agentName;
            }
        }
        if (displayTitle.isEmpty()) {
            displayTitle = "AI Assistant";
        }
        return new String[] {displayTitle, agentName, agentAvatar};
    }

    /** KB 约束回填：仅 agent 的 selected 模式回填所选 KB。 */
    private List<String> resolveKnowledgeBaseIDs(EmbedChannelEntity ch) {
        AgentLookup.AgentView agent = tryAgent(ch.getAgentId());
        if (agent == null) {
            return List.of();
        }
        JsonNode cfg = parseConfig(agent);
        if (!"selected".equals(cfg.path("kbSelectionMode").asText(""))) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        JsonNode kbs = cfg.get("knowledgeBases");
        if (kbs != null && kbs.isArray()) {
            for (JsonNode k : kbs) {
                ids.add(k.asText(""));
            }
        }
        return ids;
    }

    /** agent 查询主路径（视图；失败返回 null —— 属主域适配器已收口异常）。 */
    public AgentLookup.AgentView tryAgent(String agentId) {
        return agentLookup.view(agentId);
    }

    private static JsonNode parseConfig(AgentLookup.AgentView agent) {
        try {
            return MAPPER.readTree(agent.configJson() == null ? "{}" : agent.configJson());
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    /** allowed_origins 列值解析：列值 "null"/空/坏 JSON → 空列表（响应 null 的来源）。 */
    public static List<String> allowedOriginsList(EmbedChannelEntity ch) {
        String raw = ch.getAllowedOrigins();
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(raw);
            if (!node.isArray()) {
                return List.of();
            }
            List<String> origins = new ArrayList<>();
            for (JsonNode n : node) {
                origins.add(n.asText(""));
            }
            return origins;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** embed 会话描述标记：前缀 + 渠道 id。 */
    public static String embedSessionDescription(String channelId) {
        return EMBED_SESSION_MARKER_PREFIX + channelId;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 占位：TenantContext 出口的 tenant 归一（供 filter 使用）。 */
    public static long currentTenantOrZero() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0L : tid;
    }
}
