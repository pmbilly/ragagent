package com.ragagent.config.route;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.apikey.controller.filter.APIKeyGateResponses;
import com.ragagent.config.api.ConfigCode;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResultMarkers;
import com.ragagent.framework.web.DeniedAuditorRegistry;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 统一路由策略拦截器：原 {@code RbacInterceptor}（角色下限）与
 * {@code APIKeyGateInterceptor}（API-Key 能力维度）合一。
 *
 * <p><b>分派顺序</b>（与原双拦截器链语义逐字等价）：</p>
 * <ol>
 *   <li>ASYNC 派发跳过（SseEmitter completeError 的重入不做二次鉴权）；</li>
 *   <li>PathTenantMatch（URL 租户 == 活动租户，先于一切主体分派）；</li>
 *   <li>API-Key 主体 → 仅当路径落在原 APIKeyGate 覆盖面内才做能力判定
 *       （{@code /api/v1/**} 排除 {@code /api/v1/files/**} 与沙箱终端），
 *       覆盖面相匹配的规则与文案与原 APIKeyGateInterceptor 一致；
 *       不在覆盖面内则按原 RbacInterceptor 对 API-Key 主体短路放行；</li>
 *   <li>web（JWT）主体 → 角色下限矩阵（375 条，登记顺序即语义，首个命中生效）。</li>
 * </ol>
 *
 * <p><b>注册接口</b>：同时实现原 RbacInterceptor 的
 * {@code addRule/addSystemAdminRule/addPublicRule} 与原 APIKeyRouteAuthorizer 的
 * {@code register/registerGin}，使两张策略表（RbacRoutePolicies 375 条 +
 * APIKeyRoutePolicies 291 条）的注册调用逐字不变，仅 {@code registerAll} 的
 * 参数类型换为本类。</p>
 *
 * <p><b>拒绝审计</b>：拒绝分支经 {@code DeniedAuditorRegistry}
 * （framework/web 的进程级注册点，避免与 audit 域形成包级环）。</p>
 */
public class RoutePolicyInterceptor implements HandlerInterceptor {

    private static final ObjectMapper ENVELOPE_JSON =
            JsonMappers.lenient();

    private static final Logger log = LoggerFactory.getLogger(RoutePolicyInterceptor.class);
    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final RbacRules rbac = new RbacRules();
    private final APIKeyRouteAuthorizer authorizer = new APIKeyRouteAuthorizer();
    private final TenantProperties tenantProperties;

    public RoutePolicyInterceptor(TenantProperties tenantProperties) {
        this.tenantProperties = tenantProperties;
    }

    // ── 注册接口：web 角色规则（RbacRoutePolicies 灌入，375 条） ──

    public RoutePolicyInterceptor addRule(String method, String pattern, TenantRole minRole, boolean orSystemAdmin) {
        rbac.addRule(method, pattern, minRole, orSystemAdmin);
        return this;
    }

    /** 仅系统管理员可访问（平台级端点，租户角色再高也不放行）。 */
    public RoutePolicyInterceptor addSystemAdminRule(String method, String pattern) {
        rbac.addSystemAdminRule(method, pattern);
        return this;
    }

    /** 公开/自服务路由：不设角色下限，鉴权由其它守卫负责。 */
    public RoutePolicyInterceptor addPublicRule(String method, String pattern) {
        rbac.addPublicRule(method, pattern);
        return this;
    }

    // ── 注册接口：API-Key 策略（APIKeyRoutePolicies 灌入，291 条） ──

    public void register(String method, String fullPath, APIKeyRoutePolicy policy) {
        authorizer.register(method, fullPath, policy);
    }

    public void registerGin(String method, String ginFullPath, APIKeyRoutePolicy policy) {
        authorizer.registerGin(method, ginFullPath, policy);
    }

    /** 只读查询面：守卫与测试用（registeredRoutes/declaredNodes/snapshot 等）。 */
    public APIKeyRouteAuthorizer authorizer() {
        return authorizer;
    }

    // ── 请求分派 ──

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        // SseEmitter 化后的异步错误派发（completeError→ASYNC dispatch）会重跑本拦截器，
        // 而 Filter 的 finally 在异步启动时已清 TenantContext——此时角色恒空、必 403。
        // 首派发已完成 RBAC 强制；ASYNC 派发只做错误渲染，不再校验。
        if (request.getDispatcherType() == DispatcherType.ASYNC) {
            return true;
        }
        // URL 里的租户 id 必须等于活动租户（对 Key 主体同样生效，先于主体分派）。
        if (!checkPathTenantMatch(request, response)) {
            return false;
        }
        if (APIKeyScopeContext.present()) {
            return handleApiKeyPrincipal(request, response);
        }
        return handleWebPrincipal(request, response, handler);
    }

    /**
     * API-Key 主体分派：admin 组不是放行区——主体不匹配直接拒绝；
     * visitor（原 /api/v1 覆盖面）与 open 组按能力判定（open 策略随各域迁移登记，
     * 未登记 = default deny）；组外（/api/v1/files/**、沙箱终端）按原短路放行。
     */
    private boolean handleApiKeyPrincipal(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String uri = request.getRequestURI();
        String group = ApiRouteGroups.groupOf(uri);
        if (group == null) {
            return true;
        }
        if (ApiRouteGroups.ADMIN.equals(group)) {
            // full-access Key 访问 admin 也 403：admin 只服务后台 JWT 用户。
            return APIKeyGateResponses.writeForbidden(request, response, 403,
                    AuthCode.API_KEY_SCOPE_OPERATION);
        }
        if (!isApiKeyGateCoveredPath(uri)) {
            return true;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String fullPath = pattern == null ? uri : pattern.toString();
        if (authorizer.authorize(APIKeyScopeContext.current(), request.getMethod(), fullPath)) {
            return true;
        }
        return APIKeyGateResponses.writeForbidden(request, response, 403,
                AuthCode.API_KEY_SCOPE_OPERATION);
    }

    /** 原 APIKeyGateInterceptor 的覆盖面：/api/v1/** 与 /api/open/v1/**，
     * 排除 /api/v1/files 与沙箱终端。 */
    private static boolean isApiKeyGateCoveredPath(String uri) {
        if (ApiRouteGroups.OPEN.equals(ApiRouteGroups.groupOf(uri))) {
            return true;
        }
        if (!uri.startsWith(ApiRouteGroups.VISITOR + "/")) {
            return false;
        }
        if (MATCHER.match("/api/v1/files/**", uri)) {
            return false;
        }
        return !MATCHER.match("/api/v1/sessions/*/sandbox/terminal", uri)
                && !MATCHER.match("/api/admin/v1/sessions/*/sandbox/terminal", uri);
    }

    /** web（JWT）主体的角色下限判定（原 RbacInterceptor.preHandle 的 web 部分）。 */
    private boolean handleWebPrincipal(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        RbacRules.Rule rule = rbac.match(request.getMethod(), request.getRequestURI());
        if (rule == null) {
            if (rbac.isPublic(request.getMethod(), request.getRequestURI())) {
                return true;
            }
            // 只对"真实控制器方法"默认拒绝；未映射路径继续由 Spring 返回 404。
            // 三组（admin/visitor/open）内一律 default-deny：open 组的普通 JWT
            // 不被当成 API-Key 或自动放行（REST 三组方案 WP2）。
            if (ApiRouteGroups.inAnyGroup(request.getRequestURI())
                    && handler instanceof HandlerMethod) {
                if (!tenantProperties.isRbacEnforced()) {
                    log.warn("[rbac] unmatched route (logged but not enforced): user={} path={}",
                            TenantContext.currentUserId(), request.getRequestURI());
                    return true;
                }
                return denyUnmatched(request, response);
            }
            return true;
        }
        if (check(rule)) {
            return true;
        }
        log.warn("[rbac] role insufficient: user={} have={} need={} path={}",
                TenantContext.currentUserId(), TenantContext.currentRole(),
                rule.minRole().value(), request.getRequestURI());
        try {
            Long tenantId = TenantContext.currentTenantId();
            DeniedAuditorRegistry.deniedAuditor().logDenied(
                    tenantId == null ? 0L : tenantId,
                    TenantContext.currentUserId(),
                    TenantContext.currentRole(),
                    rule.sysAdminOnly() ? "system_admin" : rule.minRole().value(),
                    routeTemplate(request, rule),
                    request.getMethod(),
                    request.getRequestURI());
        } catch (RuntimeException e) {
            log.warn("[rbac] denied-audit write failed (ignored): path={}", request.getRequestURI(), e);
        }
        response.setStatus(403);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ConfigCode denyCode = rule.sysAdminOnly()
                ? ConfigCode.SYSTEM_ADMIN_REQUIRED : ConfigCode.ROLE_INSUFFICIENT;
        String message = StaticErrorRenderer.render(denyCode, request);
        if (ApiResultMarkers.isActive(request)) {
            response.getWriter().write(forbiddenEnvelope(denyCode, message));
            return false;
        }
        response.getWriter().write("{\"error\":\"" + message + "\"}");
        return false;
    }

    /**
     * 租户资源前缀：三组统一按 {@code <组>/tenants} 识别（REST 三组方案 WP2）；
     * 组外路径（/files、/r/{token} 等）不做 URL 租户匹配。
     */
    private static String tenantResourcePrefix(String uri) {
        String base = ApiRouteGroups.groupOf(uri);
        if (base == null) {
            return null;
        }
        String prefix = base + "/tenants/";
        return uri.startsWith(prefix) ? prefix : null;
    }

    private boolean denyUnmatched(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        log.warn("[rbac] no route policy: user={} path={}",
                TenantContext.currentUserId(), request.getRequestURI());
        try {
            Long tenantId = TenantContext.currentTenantId();
            DeniedAuditorRegistry.deniedAuditor().logDenied(
                    tenantId == null ? 0L : tenantId,
                    TenantContext.currentUserId(),
                    TenantContext.currentRole(),
                    "unmatched",
                    routeTemplate(request),
                    request.getMethod(),
                    request.getRequestURI());
        } catch (RuntimeException e) {
            log.warn("[rbac] denied-audit write failed (ignored): path={}", request.getRequestURI(), e);
        }
        response.setStatus(403);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String message = StaticErrorRenderer.render(ConfigCode.NO_ROUTE_POLICY, request);
        if (ApiResultMarkers.isActive(request)) {
            response.getWriter().write(forbiddenEnvelope(ConfigCode.NO_ROUTE_POLICY, message));
            return false;
        }
        response.getWriter().write("{\"error\":\"" + message + "\"}");
        return false;
    }

    private boolean check(RbacRules.Rule rule) {
        // API-key 主体由 APIKeyGate 全权判定（能力 + KB 白名单 + default-deny），
        // 角色阶梯不适用于机器主体——角色下限规则短路放行；
        // sysAdminOnly 规则只放行平台 Key、拒绝租户 Key。
        // 注：preHandle 里 API-Key 主体已分派走，此处 apiKeyScope 恒为 null；
        // 分支保留作防御（若未来改动分派顺序，本方法仍正确）。
        TenantAPIKeyScope apiKeyScope =
                APIKeyScopeContext.current();
        if (apiKeyScope != null) {
            if (rule.sysAdminOnly()) {
                if (apiKeyScope.isPlatform()) {
                    return true;
                }
                log.warn("[rbac] system admin required: API-key principal denied path-rule={}",
                        rule.pattern());
                return false;
            }
            return true;
        }
        if (rule.sysAdminOnly()) {
            if (TenantContext.isSystemAdmin()) {
                return true;
            }
            if (!tenantProperties.isRbacEnforced()) {
                log.warn("[rbac] system-admin required (logged but not enforced): user={} path-rule={}",
                        TenantContext.currentUserId(), rule.pattern());
                return true;
            }
            return false;
        }
        if (rule.orSystemAdmin() && TenantContext.isSystemAdmin()) {
            return true;
        }
        TenantRole role = TenantRole.fromString(TenantContext.currentRole());
        if (role.hasPermission(rule.minRole())) {
            return true;
        }
        if (!tenantProperties.isRbacEnforced()) {
            log.warn("[rbac] role insufficient (logged but not enforced): user={} have={} need={}",
                    TenantContext.currentUserId(), role.value(), rule.minRole().value());
            return true;
        }
        return false;
    }

    /**
     * 对租户资源路径（{@code .../tenants/{id}/**}，三组同语义）强制 URL 里的租户
     * == 调用方活动租户。admin／open 目标模板与原 /api/v1/tenants/ 逐字一致：
     * 同错误码、平台 Key 例外、租户上下文要求（REST 三组方案 WP2）。
     */
    private boolean checkPathTenantMatch(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String uri = request.getRequestURI();
        String tenantPrefix = tenantResourcePrefix(uri);
        if (tenantPrefix == null) {
            return true;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!(pattern instanceof String p) || !p.startsWith(tenantPrefix + "{")) {
            return true;
        }
        String rest = uri.substring(tenantPrefix.length());
        int slash = rest.indexOf('/');
        String raw = (slash < 0 ? rest : rest.substring(0, slash)).trim();

        if (raw.isEmpty()) {
            throw BizException.of(ConfigCode.WORKSPACE_ID_REQUIRED, 400);
        }
        long pathTenantId;
        try {
            pathTenantId = Long.parseLong(raw);
            if (pathTenantId <= 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw BizException.of(ConfigCode.WORKSPACE_ID_INVALID, 400);
        }

        Long ctxTenantId = TenantContext.currentTenantId();
        if (ctxTenantId == null || ctxTenantId == 0) {
            log.warn("[rbac] path-tenant-match: no tenant in ctx, path={}", uri);
            throw BizException.of(ConfigCode.WORKSPACE_CONTEXT_MISSING, 401);
        }
        if (pathTenantId == ctxTenantId) {
            return true;
        }
        TenantAPIKeyScope keyScope =
                APIKeyScopeContext.current();
        if (keyScope != null && keyScope.isPlatform()) {
            return true;
        }
        log.warn("[rbac] path-tenant-match rejected: user={} ctx_tenant={} path_tenant={} path={}",
                TenantContext.currentUserId(), ctxTenantId, pathTenantId, uri);
        throw BizException.of(ConfigCode.WORKSPACE_MISMATCH, 403);
    }

    private static String routeTemplate(HttpServletRequest request, RbacRules.Rule rule) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof String s && !s.isEmpty()) {
            return s;
        }
        return rule.pattern();
    }

    private static String routeTemplate(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof String s && !s.isEmpty()) {
            return s;
        }
        return "unmatched";
    }

    /** 403 的统一外壳体（{@code {code:1002,message,data:null}}）；序列化失败回落到等价字符串。 */
    private static String forbiddenEnvelope(ConfigCode code, String message) {
        try {
            return ENVELOPE_JSON.writeValueAsString(
                    ApiResponse.fail(code.code(), message));
        } catch (RuntimeException | JsonProcessingException e) {
            return "{\"code\":" + code.code() + ",\"message\":\"" + message + "\",\"data\":null}";
        }
    }
}
