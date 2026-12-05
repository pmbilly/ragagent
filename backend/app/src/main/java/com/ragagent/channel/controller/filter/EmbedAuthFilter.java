package com.ragagent.channel.controller.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.domain.EmbedTokenStore;
import com.ragagent.channel.service.embed.EmbedChannelService;
import com.ragagent.channel.support.ChannelAuthModes;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.channel.support.EmbedRateLimiter;
import com.ragagent.channel.support.EmbedTokens;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.EmbedIdentity;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import com.ragagent.storage.support.StorageUrlContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * embed 公开面的认证过滤器（publish token 门）。
 *
 * <p>判定顺序（golden 逐条钉过）：</p>
 * <ol>
 *   <li>路径 channel_id 缺失 → 400 "channel_id is required"；</li>
 *   <li>token 只认 {@code Authorization: Embed <token>}（query/Bearer 一律不算）→
 *       401 "embed publish token is required"；</li>
 *   <li>{@code ems_} 前缀 → 解析 Redis 里的 channelId，不匹配/失败 →
 *       401 "invalid embed channel or token"；否则按渠道查（禁用 → 403 "embed channel
 *       is disabled"）；publish token 路径同理（禁用先于 token 比对，golden 钉死）；</li>
 *   <li>Origin 白名单（Origin 头优先，回落 Referer 解析；空清单全拒）→
 *       403 "origin not allowed"；</li>
 *   <li>四段限流（per-IP 分钟 / 访客或客户分钟+每日 / 渠道全局分钟 / 渠道全局每日）→ 429；</li>
 *   <li>租户存在性 → 500 "workspace unavailable"。</li>
 * </ol>
 *
 * <p>通过后写入 TenantContext：tenant=渠道租户、principal=embed_channel:tenant:channel、
 * role=viewer、userId=embed-<channelID>（合成 user），
 * 并把渠道实体挂到 request attribute {@link #CHANNEL_ATTRIBUTE} 供控制器取用。</p>
 */
public class EmbedAuthFilter extends OncePerRequestFilter {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    /** 渠道实体在请求上的键。 */
    public static final String CHANNEL_ATTRIBUTE = "embed.channel";

    private final EmbedChannelService embedService;
    private final TenantConfigLookup tenantService;
    private final EmbedRateLimiter limiter;

    public EmbedAuthFilter(EmbedChannelService embedService, TenantConfigLookup tenantService,
                           EmbedRateLimiter limiter) {
        this.embedService = embedService;
        this.tenantService = tenantService;
        this.limiter = limiter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 只拦截 /api/v1/embed/ 前缀
        return !request.getRequestURI().startsWith("/api/v1/embed/");
    }


    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        // SseEmitter 引入 async dispatch 后，本过滤器不得在异步派发阶段重复执行
        //（鉴权/清理各只跑一次；async 轮询帧的写回不走本过滤器的安全语义）。
        return true;
    }

    /** 票据解析结果：渠道 + 会话票绑定的客户 id + 是否控制台预览票。 */
    private record Resolved(EmbedChannelEntity channel, String customerId, boolean preview) {
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String channelId = channelIdFromPath(request.getRequestURI());
        if (channelId.isEmpty()) {
            writePlain(response, request, 400, ChannelCode.FILTER_CHANNEL_ID_REQUIRED);
            return;
        }
        String token = extractEmbedToken(request);
        if (token.isEmpty()) {
            writePlain(response, request, 401, ChannelCode.FILTER_PUBLISH_TOKEN_REQUIRED);
            return;
        }
        // 访客 id：合法时随身份入上下文（会话归属校验与历史会话列表都用它）
        String visitor = trim(request.getHeader("X-Embed-Visitor"));
        if (!visitor.isEmpty() && !EmbedTokens.validVisitorId(visitor)) {
            writePlain(response, request, 400, ChannelCode.INVALID_VISITOR_ID);
            return;
        }
        Resolved resolved = resolveTicket(request, response, channelId, token);
        if (resolved == null) {
            return;
        }
        EmbedChannelEntity ch = resolved.channel();
        if (!requiredModeAllows(request, response, ch, resolved)) {
            return;
        }
        String origin = requestOrigin(request);
        if (!originAllowed(origin, EmbedChannelService.allowedOriginsList(ch))) {
            writePlain(response, request, 403, ChannelCode.ORIGIN_NOT_ALLOWED);
            return;
        }
        if (!rateLimitAllowed(request, response, channelId, ch,
                resolved.customerId(), visitor)) {
            return;
        }
        if (!tenantPresent(request, response, ch)) {
            return;
        }
        bindIdentityAndChain(request, response, chain, channelId, ch, resolved.customerId(), visitor);
    }

    /** 票据解析：会话票走 Redis 绑定，否则按渠道密钥；失败已写响应并返回 null。 */
    private Resolved resolveTicket(HttpServletRequest request, HttpServletResponse response,
                                   String channelId, String token) throws IOException {
        try {
            if (EmbedTokens.isSessionToken(token)) {
                EmbedTokenStore.SessionBinding binding = embedService.resolveSessionBinding(token);
                if (binding == null || !binding.channelId().equals(channelId)) {
                    writePlain(response, request, 401, ChannelCode.TOKEN_INVALID);
                    return null;
                }
                return new Resolved(embedService.lookupEnabledChannel(channelId), binding.customerId(), binding.isPreview());
            }
            return new Resolved(embedService.lookupForEmbed(channelId, token), "", false);
        } catch (EmbedError e) {
            if (e.kind == EmbedError.Kind.CHANNEL_DISABLED) {
                writePlain(response, request, 403, ChannelCode.EMBED_CHANNEL_DISABLED);
            } else {
                writePlain(response, request, 401, ChannelCode.TOKEN_INVALID);
            }
            return null;
        }
    }

    /**
     * required 渠道的会话票入口规则：客户票放行；控制台预览票放行（管理面预览不能被
     * 登录模式锁死）；匿名会话票 403；渠道密钥只放行 exchange 与 config 两端点。
     * 渠道切到 required 后，存量匿名票立即失效，不用等 30 分钟过期。
     */
    private boolean requiredModeAllows(HttpServletRequest request, HttpServletResponse response,
                                       EmbedChannelEntity ch, Resolved resolved) throws IOException {
        if (!ChannelAuthModes.REQUIRED.equals(ChannelAuthModes.normalize(ch.getAuthMode()))) {
            return true;
        }
        if (!resolved.customerId().isEmpty() || resolved.preview()) {
            return true;
        }
        boolean sessionTicket = EmbedTokens.isSessionToken(
                trim(request.getHeader("Authorization")).replaceFirst("^Embed ", ""));
        if (sessionTicket) {
            writePlain(response, request, 403, ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED);
            return false;
        }
        String path = request.getRequestURI();
        boolean mintOrConfig = path.endsWith("/exchange") || path.endsWith("/config");
        if (!mintOrConfig) {
            writePlain(response, request, 403, ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED);
            return false;
        }
        return true;
    }

    /**
     * 四段限流（per-IP 分钟 / 访客或客户分钟+每日 / 渠道全局分钟 / 渠道全局每日）；
     * 命中已写 429 并返回 false。
     *
     * <p>访客段按 {@code visitor:<channelId>:<visitorId>} 独立计数（登录客户用
     * {@code customer:<channelId>:<customerId>}）：同 IP 多访客互不挤占，单访客刷量
     * 不再只靠渠道全局兜底。没有访客标识的请求只受 per-IP 与渠道全局约束。</p>
     *
     * <p>换票（exchange）豁免 per-IP 与访客桶：安全模式下它由宿主后端发出，所有访客共用
     * 同一个源 IP/无访客标识；且该端点已被渠道密钥鉴权。渠道全局每分钟与每日照常约束它。</p>
     */
    private boolean rateLimitAllowed(HttpServletRequest request, HttpServletResponse response,
                                     String channelId, EmbedChannelEntity ch,
                                     String customerId, String visitor) throws IOException {
        boolean tokenMint = request.getRequestURI().endsWith("/exchange");
        if (!tokenMint) {
            String perMinuteKey = channelId + ":" + clientIp(request);
            if (!limiter.allow(perMinuteKey, EmbedRateLimiter.MINUTE_MILLIS, ch.getRateLimitPerMinute())) {
                writePlain(response, request, 429, ChannelCode.RATE_LIMIT_EXCEEDED);
                return false;
            }
            String visitorKey = visitorBucketKey(channelId, customerId, visitor);
            if (!visitorKey.isEmpty()) {
                if (!limiter.allow(visitorKey, EmbedRateLimiter.MINUTE_MILLIS,
                        ch.getVisitorRateLimitPerMinute())) {
                    writePlain(response, request, 429, ChannelCode.RATE_LIMIT_EXCEEDED);
                    return false;
                }
                if (!limiter.allow(visitorKey, EmbedRateLimiter.DAY_MILLIS,
                        ch.getVisitorRateLimitPerDay())) {
                    writePlain(response, request, 429, ChannelCode.DAILY_LIMIT_EXCEEDED);
                    return false;
                }
            }
        }
        if (!limiter.allow(channelId + ":__global", EmbedRateLimiter.MINUTE_MILLIS,
                EmbedRateLimiter.globalPerMinute(ch.getRateLimitPerMinute()))) {
            writePlain(response, request, 429, ChannelCode.RATE_LIMIT_EXCEEDED);
            return false;
        }
        if (!limiter.allow(channelId, EmbedRateLimiter.DAY_MILLIS, ch.getRateLimitPerDay())) {
            writePlain(response, request, 429, ChannelCode.DAILY_LIMIT_EXCEEDED);
            return false;
        }
        return true;
    }

    /** 租户存在性（下线渠道的租户 → 500 workspace unavailable）。 */
    private boolean tenantPresent(HttpServletRequest request, HttpServletResponse response,
                                 EmbedChannelEntity ch)
            throws IOException {
        try {
            if (!tenantService.exists(ch.getTenantId() == null ? 0 : ch.getTenantId())) {
                writePlain(response, request, 500, ChannelCode.WORKSPACE_UNAVAILABLE);
                return false;
            }
        } catch (RuntimeException e) {
            writePlain(response, request, 500, ChannelCode.WORKSPACE_UNAVAILABLE);
            return false;
        }
        return true;
    }

    private void bindIdentityAndChain(HttpServletRequest request, HttpServletResponse response,
                                      FilterChain chain, String channelId, EmbedChannelEntity ch,
                                      String customerId, String visitor)
            throws ServletException, IOException {
        String syntheticUser = "embed-" + channelId;
        // 已登录客户按 customer 主体记账（记忆挂 customer:<id>）；匿名会话维持渠道主体。
        String principalType = customerId.isEmpty()
                ? TenantContext.PrincipalTypes.EMBED_CHANNEL
                : TenantContext.PrincipalTypes.CUSTOMER;
        String principalId = customerId.isEmpty()
                ? ch.getTenantId() + ":" + channelId
                : customerId;
        TenantContext.set(ch.getTenantId(),
                new TenantContext.Principal(principalType, principalId),
                TenantRole.VIEWER.value(),
                false, syntheticUser, false);
        TenantContext.setEmbedIdentity(new EmbedIdentity(visitor, customerId));
        request.setAttribute(CHANNEL_ATTRIBUTE, ch);
        try {
            chain.doFilter(request, response);
        } finally {
            // 嵌入访客上下文只属于本请求，请求结束必须清空。
            // StorageUrlContext 的 forced-handle 同样在此收口——它的 javadoc 明确
            // "生命周期由设置方负责"，漏清会把 handle 钉死泄漏到线程的下个请求。
            TenantContext.clear();
            StorageUrlContext.clear();
        }
    }

    /**
     * 渠道 id 取自路径第二段。
     * （embed 公开路由的第一层路径段固定是渠道 id。）
     */
    static String channelIdFromPath(String uri) {
        String prefix = "/api/v1/embed/";
        if (!uri.startsWith(prefix)) {
            return "";
        }
        String rest = uri.substring(prefix.length());
        int slash = rest.indexOf('/');
        String id = slash >= 0 ? rest.substring(0, slash) : rest;
        return id.trim();
    }

    /** 提取令牌：只认 "Embed " 前缀。 */
    static String extractEmbedToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Embed ")) {
            return auth.substring("Embed ".length()).trim();
        }
        return "";
    }

    /** 请求来源：Origin 头优先，回落 Referer 的 scheme://host。 */
    static String requestOrigin(HttpServletRequest request) {
        String o = trim(request.getHeader("Origin"));
        if (!o.isEmpty()) {
            return o;
        }
        String ref = trim(request.getHeader("Referer"));
        if (ref.isEmpty()) {
            return "";
        }
        java.net.URI u;
        try {
            u = java.net.URI.create(ref);
        } catch (IllegalArgumentException e) {
            return "";
        }
        if (u.getScheme() == null || u.getScheme().isEmpty() || u.getHost() == null) {
            return "";
        }
        int port = u.getPort();
        if (port < 0) {
            return u.getScheme() + "://" + u.getHost();
        }
        return u.getScheme() + "://" + u.getHost() + ":" + port;
    }

    /** 来源白名单（空清单全拒；"*" 全放；"*." 后缀匹配；大小写不敏感精确匹配）。 */
    static boolean originAllowed(String origin, List<String> allowed) {
        if (allowed.isEmpty()) {
            return false;
        }
        if (origin.isEmpty()) {
            return false;
        }
        for (String pattern : allowed) {
            String p = pattern == null ? "" : pattern.trim();
            if (p.isEmpty()) {
                continue;
            }
            if ("*".equals(p) || p.equalsIgnoreCase(origin)) {
                return true;
            }
            if (p.startsWith("*.")) {
                String suffix = p.substring(1);
                if (origin.toLowerCase(java.util.Locale.ROOT)
                        .endsWith(suffix.toLowerCase(java.util.Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 访客段桶键：登录客户优先（升级后不重复计 visitor）；无标识返回空串。 */
    static String visitorBucketKey(String channelId, String customerId, String visitor) {
        if (customerId != null && !customerId.isEmpty()) {
            return "customer:" + channelId + ":" + customerId;
        }
        if (visitor != null && !visitor.isEmpty()) {
            return "visitor:" + channelId + ":" + visitor;
        }
        return "";
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isEmpty()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr() == null ? "" : request.getRemoteAddr();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static void writePlain(HttpServletResponse response, HttpServletRequest request,
            int status, ChannelCode code, Object... args) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", StaticErrorRenderer.render(code, request, args));
        response.getWriter().write(MAPPER.writeValueAsString(body));
    }
}
