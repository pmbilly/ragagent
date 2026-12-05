package com.ragagent.auth.controller.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.service.account.ValidatedToken;
import com.ragagent.auth.service.tenant.TenantMemberService;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * JWT 认证装配支持（沙箱终端 WS 等非过滤器入口复用）。
 *
 * <p>本 bean 承载「给已解析的用户安装与 Auth 中间件相同的认证会话」这条能力链
 * （空间解析 → 成员判定 → 角色装配），从 {@link AuthFilter} 抽出：{@code AuthFilter}
 * 不是 Spring bean（{@code WebConfig} 里 {@code new AuthFilter(...)} 塞进
 * {@code FilterRegistrationBean}），而 {@code SandboxTerminalController}
 * 需要注入这条能力——过滤器依赖网保持小（本类只依赖 user/tenant/member 服务与
 * TenantProperties，不碰 APIKeyAuthChannel）。{@code AuthFilter} 自身的通道 2
 * （Bearer JWT）同样委托本类，保证两条入口的认证装配逻辑只有一份。</p>
 */
@Component
public class WsAuthService {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private static final Logger log = LoggerFactory.getLogger(WsAuthService.class);

    private final TenantService tenantService;
    private final TenantMemberService memberService;
    private final TenantProperties tenantProperties;

    public WsAuthService(TenantService tenantService,
                         TenantMemberService memberService,
                         TenantProperties tenantProperties) {
        this.tenantService = tenantService;
        this.memberService = memberService;
        this.tenantProperties = tenantProperties;
    }

    /**
     * 给**已解析**的用户安装与 Auth 中间件相同的认证会话。浏览器 WS 握手带不了
     * Authorization 头——票据在 handler 内解析出 user 后，由本方法完成空间解析、
     * 成员判定与角色装配（tenant 取 jwtTenantID，除非调用方已带 X-Tenant-ID 头）。
     * 返回 false 表示响应已写入。
     */
    public boolean attachAuthenticatedUser(HttpServletRequest request, HttpServletResponse response,
                                           User user, long jwtTenantId) throws IOException {
        if (user == null) {
            writeUnauthorized(request, response, AuthCode.INVALID_OR_EXPIRED_TOKEN);
            return false;
        }
        if (jwtTenantId != 0
                && (request.getHeader("X-Tenant-ID") == null
                        || request.getHeader("X-Tenant-ID").trim().isEmpty())) {
            // 只改本请求可见的头
            request = new jakarta.servlet.http.HttpServletRequestWrapper(request) {
                @Override
                public String getHeader(String name) {
                    if ("X-Tenant-ID".equalsIgnoreCase(name)) {
                        return Long.toUnsignedString(jwtTenantId);
                    }
                    return super.getHeader(name);
                }

                @Override
                public java.util.Enumeration<String> getHeaders(String name) {
                    if ("X-Tenant-ID".equalsIgnoreCase(name)) {
                        return java.util.Collections.enumeration(
                                java.util.List.of(Long.toUnsignedString(jwtTenantId)));
                    }
                    return super.getHeaders(name);
                }
            };
        }
        return authenticateBearerUser(request, response, new ValidatedToken(user, jwtTenantId));
    }

    /**
     * JWT 用户认证装配。
     * 返回 true 表示可继续链路；false 表示响应已写入。
     */
    boolean authenticateBearerUser(HttpServletRequest request, HttpServletResponse response,
                                ValidatedToken vt) throws IOException {
        User user = vt.user();
        long homeTenantId = user.getTenantId() == null ? 0 : user.getTenantId();

        TargetResolution target = resolveTargetTenant(request, response, vt, homeTenantId);
        if (target == null) {
            return false;
        }

        if (target.tenantId() == 0) {
            // 无可用空间：身份级路由放行 tenantless，其余 TENANT_REQUIRED
            if (AuthFilter.isTenantOptionalAPI(request.getRequestURI(), request.getMethod())) {
                TenantContext.set(null, TenantContext.webUserPrincipal(IdCodec.format(user.getId())), null, user.isIsSystemAdmin(), IdCodec.format(user.getId()), user.isCanAccessAllTenants());
                return true;
            }
            response.setStatus(409);
            // JSON 键按字母序：code < error
            writeTaggedError(request, response, 409, "TENANT_REQUIRED", AuthCode.WORKSPACE_REQUIRED);
            return false;
        }

        TenantRowView tenant = target.tenant();
        if (tenant == null) {
            tenant = tenantService.getTenantById(target.tenantId());
            if (tenant == null) {
                log.warn("[auth] tenant lookup failed: tenant={} user={}", target.tenantId(), user.getId());
                writeUnauthorized(request, response, AuthCode.INVALID_WORKSPACE);
                return false;
            }
        }

        TenantRole role = resolveTenantRole(user, target.tenantId(), target.crossTenantSwitch());
        if (role == null) {
            // 强制 RBAC 且无任何成员关系 → 403（fail-open 已在 resolveTenantRole 内部处理）
            log.warn("User {} has no active membership in tenant {}", user.getId(), target.tenantId());
            writePlainError(request, response, 403, AuthCode.NOT_A_MEMBER);
            return false;
        }

        log.info("[auth] resolved role={} for user={} in tenant={} (jwt_tenant={}, header={}, cross_switch={})",
                role.value(), user.getId(), target.tenantId(), vt.tenantId(),
                request.getHeader("X-Tenant-ID"), target.crossTenantSwitch());
        TenantContext.set(target.tenantId(), TenantContext.webUserPrincipal(IdCodec.format(user.getId())), role.value(),
                user.isIsSystemAdmin(), IdCodec.format(user.getId()), user.isCanAccessAllTenants());
        return true;
    }

    /**
     * 目标空间解析。
     * 优先级：X-Tenant-ID 头 → JWT tenant claim（fallback user.TenantID）→ 首个 active membership。
     * 返回 null 表示响应已写入（畸形头/无权限/目标不存在）。
     */
    private TargetResolution resolveTargetTenant(HttpServletRequest request, HttpServletResponse response,
                                                 ValidatedToken vt, long homeTenantId) throws IOException {
        long targetTenantId = vt.tenantId();
        if (targetTenantId == 0) {
            targetTenantId = homeTenantId;
        }

        String tenantHeader = request.getHeader("X-Tenant-ID");
        if (tenantHeader != null && !tenantHeader.isEmpty()) {
            long parsedTenantId;
            try {
                parsedTenantId = Long.parseLong(tenantHeader);
            } catch (NumberFormatException e) {
                parsedTenantId = 0;
            }
            // 负数/0/溢出均视为畸形
            if (parsedTenantId <= 0) {
                log.warn("Invalid X-Tenant-ID header from user={}: \"{}\"", vt.user().getId(), tenantHeader);
                writePlainError(request, response, 400, AuthCode.INVALID_TENANT_HEADER);
                return null;
            }
            if (!isTenantAccessible(vt.user(), parsedTenantId)) {
                log.warn("User {} attempted to access tenant {} without permission",
                        vt.user().getId(), parsedTenantId);
                writePlainError(request, response, 403, AuthCode.TARGET_WORKSPACE_FORBIDDEN);
                return null;
            }
            TenantRowView targetTenant = tenantService.getTenantById(parsedTenantId);
            if (targetTenant == null) {
                log.warn("Error getting target tenant by ID: tenantID={}", parsedTenantId);
                writePlainError(request, response, 400, AuthCode.INVALID_TARGET_WORKSPACE);
                return null;
            }
            log.info("User {} switching to tenant {}", vt.user().getId(), parsedTenantId);
            return new TargetResolution(parsedTenantId, targetTenant, parsedTenantId != homeTenantId);
        }

        if (targetTenantId == 0) {
            targetTenantId = resolveFirstMembershipTarget(vt.user());
        }
        return new TargetResolution(targetTenantId, null, targetTenantId != homeTenantId);
    }

    /** 目标空间可访问性：home / 跨空间超管 / active membership */
    private boolean isTenantAccessible(User user, long targetTenantId) {
        if (user == null || targetTenantId == 0) {
            return false;
        }
        long home = user.getTenantId() == null ? 0 : user.getTenantId();
        if (home == targetTenantId) {
            return true;
        }
        TenantMember m = memberService.getMembership(IdCodec.format(user.getId()), targetTenantId);
        return m != null && TenantMemberService.STATUS_ACTIVE.equals(m.getStatus());
    }

    /** 首个 active membership 的空间 id（无则 0） */
    private long resolveFirstMembershipTarget(User user) {
        if (user == null) {
            return 0;
        }
        List<TenantMember> members = memberService.listByUser(IdCodec.format(user.getId()));
        for (TenantMember member : members) {
            if (member == null
                    || member.getTenantId() == null || member.getTenantId() == 0
                    || !TenantMemberService.STATUS_ACTIVE.equals(member.getStatus())) {
                continue;
            }
            if (tenantService.getTenantById(member.getTenantId()) != null) {
                return member.getTenantId();
            }
        }
        return 0;
    }

    /**
     * 目标空间角色解析。返回 null 表示拒绝（调用方 403）：
     *  1. active membership → 该行 role
     *  2. 跨空间超管（crossTenantSwitch && CanAccessAllTenants）→ 临时 Admin（不落库）
     *  3. 孤儿空间自愈：home tenant 且无任何 active 成员 → 自动晋升 Owner 并落库
     *  4. EnableRBAC（默认 true）→ null；否则 fail-open Admin
     */
    private TenantRole resolveTenantRole(User user, long targetTenantId, boolean crossTenantSwitch) {
        TenantMember member = memberService.getMembership(IdCodec.format(user.getId()), targetTenantId);
        if (member != null && TenantMemberService.STATUS_ACTIVE.equals(member.getStatus())) {
            return TenantRole.fromString(member.getRole());
        }

        if (crossTenantSwitch && user.isCanAccessAllTenants()) {
            log.info("[auth] resolveTenantRole step2 (cross-tenant superuser) -> Admin: user={} tenant={}",
                    user.getId(), targetTenantId);
            return TenantRole.ADMIN;
        }

        long home = user.getTenantId() == null ? 0 : user.getTenantId();
        boolean isHomeTenant = !crossTenantSwitch && targetTenantId == home;
        if (isHomeTenant && !memberService.hasAnyActiveMembers(targetTenantId)) {
            try {
                memberService.addMember(IdCodec.format(user.getId()), targetTenantId, TenantRole.OWNER.value(), null);
                log.info("[audit] Auto-promoted user {} to Owner of orphan tenant {} (home_tenant=true)",
                        user.getId(), targetTenantId);
                return TenantRole.OWNER;
            } catch (RuntimeException e) {
                log.warn("Failed to auto-promote user {} in tenant {}", user.getId(), targetTenantId, e);
            }
        }

        if (tenantProperties.isRbacEnforced()) {
            log.warn("[auth] resolveTenantRole step4 fail-closed (EnableRBAC=true): user={} tenant={}",
                    user.getId(), targetTenantId);
            return null;
        }
        log.warn("[auth] resolveTenantRole step4 fail-open (EnableRBAC=false) -> Admin: user={} tenant={}",
                user.getId(), targetTenantId);
        return TenantRole.ADMIN;
    }

    private record TargetResolution(long tenantId, TenantRowView tenant, boolean crossTenantSwitch) {}

    // ── 响应写入（契约逐字符锁定，golden 测试比对） ──────────────────────────

    /** 401 响应体：{"error":"Unauthorized: ..."}（按请求 Locale 渲染业务码）。 */
    static void writeUnauthorized(HttpServletRequest request, HttpServletResponse response,
                                  AuthCode code, Object... args) throws IOException {
        writePlainError(request, response, 401, code, args);
    }

    static void writePlainError(HttpServletRequest request, HttpServletResponse response, int status,
                                AuthCode code, Object... args) throws IOException {
        response.setStatus(status);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", StaticErrorRenderer.render(code, request, args));
        writeJson(response, MAPPER.writeValueAsString(body));
    }

    /** 工作区必填：{"code":"TENANT_REQUIRED","error":"..."}（键按字母序）。 */
    static void writeTaggedError(HttpServletRequest request, HttpServletResponse response, int status,
                                 String tag, AuthCode code) throws IOException {
        response.setStatus(status);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", tag);
        body.put("error", StaticErrorRenderer.render(code, request));
        writeJson(response, MAPPER.writeValueAsString(body));
    }

    static void writeJson(HttpServletResponse response, String body) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
    }
}
