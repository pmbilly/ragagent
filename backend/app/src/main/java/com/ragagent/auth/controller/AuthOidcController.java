package com.ragagent.auth.controller;

import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.assembler.AuthAssembler;
import com.ragagent.auth.controller.vo.OidcAuthUrlRespVo;
import com.ragagent.auth.controller.vo.OidcConfigRespVo;
import com.ragagent.auth.dto.OidcAuthUrlResponse;
import com.ragagent.auth.dto.OidcConfigResponse;
import com.ragagent.auth.service.OidcConfig;
import com.ragagent.auth.service.OidcService;
import com.ragagent.auth.service.OidcStateCodec;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.text.UnicodeText;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * OIDC 端点：/oidc/config|url|start|callback 四端点与
 * 共享辅助（nonce cookie 绑定、state 解码、302 字节形态、HTML/URL 转义）。
 *
 * 端点行为（与 AuthController 其余端点同域）：
 * - GET /oidc/{config,url,start,callback}：
 *   302 的字节行为（body=`<a href="<html 转义 Location>">Found</a>.\n\n`，
 *   Content-Type: text/html; charset=utf-8）；enabled 后的网络步整体推迟。
 */
@RestController
@ApiResult
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class AuthOidcController {

    private static final Logger log = LoggerFactory.getLogger(AuthOidcController.class);

    private final OidcConfig oidcConfig;
    private final OidcService oidcService;
    private final OidcStateCodec oidcStateCodec;
    private final SystemSettingGateway settingService;

    public AuthOidcController(OidcConfig oidcConfig,
                              OidcService oidcService,
                              OidcStateCodec oidcStateCodec,
                              SystemSettingGateway settingService) {
        this.oidcConfig = oidcConfig;
        this.oidcService = oidcService;
        this.oidcStateCodec = oidcStateCodec;
        this.settingService = settingService;
    }

    // ── GET /oidc/config（无鉴权公共读） ────────────────────────────────────

    @GetMapping("/oidc/config")
    public ResponseEntity<OidcConfigRespVo> getOidcConfig() {
        boolean enabled = oidcConfig != null && oidcConfig.isEnable();
        String providerDisplayName = oidcConfig == null ? ""
                : UnicodeText.trim(oidcConfig.getProviderDisplayName());
        return ResponseEntity.ok(
                AuthAssembler.toOidcConfigVo(new OidcConfigResponse(enabled, providerDisplayName)));
    }

    // ── GET /oidc/url ───────────────────────────────────────────────────────

    @GetMapping("/oidc/url")
    public ResponseEntity<OidcAuthUrlRespVo> getOidcAuthorizationUrl(
            @RequestParam(value = "redirect_uri", required = false) String redirectUri,
            HttpServletRequest request, HttpServletResponse response) {
        String trimmed = UnicodeText.trim(redirectUri == null ? "" : redirectUri);
        if (trimmed.isEmpty()) {
            throw BizException.of(AuthCode.OIDC_REDIRECT_URI_REQUIRED, 400);
        }
        OidcService.AuthorizationUrl result = authorizationUrlOr403(trimmed);
        // 绑定 state nonce 到浏览器，防授权码被重放到受害者回调
        setOidcNonceCookie(request, response, result.nonce());
        return ResponseEntity.ok(AuthAssembler.toOidcAuthUrlVo(new OidcAuthUrlResponse(
                result.providerDisplayName(), result.authorizationUrl(), result.state())));
    }

    // ── GET /oidc/start（直接 302 到 IdP） ─────────────────────────────────

    @GetMapping("/oidc/start")
    public ResponseEntity<String> oidcStart(HttpServletRequest request, HttpServletResponse response) {
        OidcService.AuthorizationUrl result = authorizationUrlOr403(oidcCallbackUrl(request));
        setOidcNonceCookie(request, response, result.nonce());
        return AuthOidcController.redirectFound(result.authorizationUrl());
    }

    // ── GET /oidc/callback ──────────────────────────────────────────────────

    @GetMapping("/oidc/callback")
    public ResponseEntity<String> oidcRedirectCallback(
            @RequestParam(value = "error", required = false) String providerError,
            @RequestParam(value = "error_description", required = false) String errorDescription,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "code", required = false) String code,
            HttpServletRequest request, HttpServletResponse response) {
        final String frontendRedirectUri = "/";

        String err = UnicodeText.trim(providerError == null ? "" : providerError);
        if (!err.isEmpty()) {
            String redirectUrl = frontendRedirectUri + "#oidc_error=" + AuthOidcController.urlQueryEscape(err);
            String desc = UnicodeText.trim(errorDescription == null ? "" : errorDescription);
            if (!desc.isEmpty()) {
                redirectUrl += "&oidc_error_description=" + AuthOidcController.urlQueryEscape(desc);
            }
            return AuthOidcController.redirectFound(redirectUrl);
        }

        OidcStateCodec.Payload decoded = decodeOidcState(
                UnicodeText.trim(state == null ? "" : state), request);
        if (decoded == null) {
            return AuthOidcController.redirectFound(frontendRedirectUri + "#oidc_error=" + AuthOidcController.urlQueryEscape("invalid_state"));
        }
        // 一次性：校验后立即清除绑定 cookie
        response.addHeader("Set-Cookie", AuthOidcController.OIDC_NONCE_COOKIE_NAME + "=; Path=/; Max-Age=0; HttpOnly");

        String trimmedCode = UnicodeText.trim(code == null ? "" : code);
        if (trimmedCode.isEmpty()) {
            return AuthOidcController.redirectFound(frontendRedirectUri + "#oidc_error=" + AuthOidcController.urlQueryEscape("missing_code"));
        }

        try {
            oidcService.loginWithOidc(trimmedCode, UnicodeText.trim(decoded.redirectUri()),
                    AuthDefaultTenantMode.resolve(settingService));
        } catch (OidcService.OidcException e) {
            return AuthOidcController.redirectFound(frontendRedirectUri + "#oidc_error=" + AuthOidcController.urlQueryEscape("login_failed")
                    + "&oidc_error_description=" + AuthOidcController.urlQueryEscape(e.getMessage()));
        }
        // 成功分支不可达：loginWithOidc 的网络步整体推迟，必抛 OidcException。
        // encodeOIDCCallbackPayload / !resp.Success 分支随之推迟。
        throw BizException.of(AuthCode.OIDC_CALLBACK_STATE_INVALID, 500);
    }

    // ── OIDC 共享辅助 ───────────────────────────────────────────────────────

    /** OIDC nonce cookie 的名字与有效期。 */
    static final String OIDC_NONCE_COOKIE_NAME = "ragagent_oidc_nonce";
    static final int OIDC_NONCE_COOKIE_MAX_AGE = 600;


    OidcService.AuthorizationUrl authorizationUrlOr403(String redirectUri) {
        try {
            return oidcService.getAuthorizationUrl(redirectUri);
        } catch (OidcService.OidcException e) {
            log.error("Failed to generate OIDC authorization URL", e);
            throw new BizException(AppError.of(AuthCode.OIDC_AUTHORIZATION_UNAVAILABLE, 403)
                    .withDetails(e.getMessage()));
        }
    }
    static void setOidcNonceCookie(HttpServletRequest request, HttpServletResponse response,
                                           String nonce) {
        if (nonce == null || nonce.isEmpty()) {
            return;
        }
        boolean secure = request.isSecure()
                || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        StringBuilder sb = new StringBuilder(AuthOidcController.OIDC_NONCE_COOKIE_NAME).append('=').append(nonce)
                .append("; Path=/; Max-Age=").append(AuthOidcController.OIDC_NONCE_COOKIE_MAX_AGE);
        if (secure) {
            sb.append("; Secure");
        }
        sb.append("; HttpOnly; SameSite=Lax");
        response.addHeader("Set-Cookie", sb.toString());
    }
    static String oidcCallbackUrl(HttpServletRequest request) {
        String scheme = "http";
        if (request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) {
            scheme = "https";
        }
        return scheme + "://" + request.getHeader("Host") + "/api/v1/auth/oidc/callback";
    }
    OidcStateCodec.Payload decodeOidcState(String rawState, HttpServletRequest request) {
        OidcStateCodec.Payload payload;
        try {
            payload = oidcStateCodec.verify(rawState);
        } catch (OidcStateCodec.StateException e) {
            return null;
        }
        String cookieNonce = null;
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (AuthOidcController.OIDC_NONCE_COOKIE_NAME.equals(c.getName())) {
                    cookieNonce = c.getValue();
                    break;
                }
            }
        }
        if (cookieNonce == null || UnicodeText.trim(cookieNonce).isEmpty()) {
            return null;
        }
        if (!cookieNonce.equals(payload.nonce())) {
            return null;
        }
        return payload;
    }
    static ResponseEntity<String> redirectFound(String location) {
        String body = "<a href=\"" + htmlEscapeString(location) + "\">Found</a>.\n\n";
        return ResponseEntity.status(302)
                .header("Location", location)
                .header("Content-Type", "text/html; charset=utf-8")
                .body(body);
    }
    static String htmlEscapeString(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            switch (s.charAt(i)) {
                case '&' -> sb.append("&amp;");
                case '\'' -> sb.append("&#39;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&#34;");
                default -> sb.append(s.charAt(i));
            }
        }
        return sb.toString();
    }
    static String urlQueryEscape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            switch (value.charAt(i)) {
                case '%' -> sb.append("%25");
                case ' ' -> sb.append("%20");
                case '#' -> sb.append("%23");
                case '&' -> sb.append("%26");
                case '+' -> sb.append("%2B");
                case '=' -> sb.append("%3D");
                case '?' -> sb.append("%3F");
                default -> sb.append(value.charAt(i));
            }
        }
        return sb.toString();
    }
}
