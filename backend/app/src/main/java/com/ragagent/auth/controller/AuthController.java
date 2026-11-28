package com.ragagent.auth.controller;

import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.api.UserPreferences;
import com.ragagent.auth.assembler.AuthAssembler;
import com.ragagent.auth.controller.vo.AuthConfigRespVo;
import com.ragagent.auth.controller.vo.AuthLoginRespVo;
import com.ragagent.auth.controller.vo.CurrentUserRespVo;
import com.ragagent.auth.controller.vo.InvitationLookupRespVo;
import com.ragagent.auth.controller.vo.UserInfoVo;
import com.ragagent.auth.dto.AuthConfigResponse;
import com.ragagent.auth.dto.AuthLoginResponse;
import com.ragagent.auth.dto.ChangePasswordRequest;
import com.ragagent.auth.dto.CurrentUserResponse;
import com.ragagent.auth.dto.InvitationLookupRequest;
import com.ragagent.auth.dto.InvitationLookupResponse;
import com.ragagent.auth.dto.InvitationLookupView;
import com.ragagent.auth.dto.LoginRequest;
import com.ragagent.auth.dto.Membership;
import com.ragagent.auth.dto.RegisterByInviteRequest;
import com.ragagent.auth.dto.RegisterRequest;
import com.ragagent.auth.dto.TenantResponse;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.dto.UpdatePreferencesRequest;
import com.ragagent.auth.dto.UserCapabilities;
import com.ragagent.auth.dto.UserInfo;
import com.ragagent.auth.service.AuthAccountService;
import com.ragagent.auth.service.LoginResult;
import com.ragagent.auth.service.PasswordPolicy;
import com.ragagent.auth.service.TenantInvitationReadService;
import com.ragagent.auth.service.TenantService;
import com.ragagent.auth.service.TokenValidationException;
import com.ragagent.auth.service.UserService;
import com.ragagent.auth.service.UserSessionService;
import com.ragagent.auth.service.ValidatedToken;
import com.ragagent.auth.system.dto.SystemSettingRegistry;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.text.UnicodeText;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.framework.web.RejectEmptyBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.security.SecureRandom;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证端点（登录 / 注册 / 会话 / OIDC）。
 *
 * 端点清单：
 * - POST /login             登录
 * - POST /register          invite_only 门 → binding → 消毒 →
 *                           空值 → 密码策略 → Register（建四表）→ 201
 * - POST /auto-setup        非 lite 部署恒 403
 * - POST /register-by-invite /invitations/lookup
 * - GET  /config            注册模式 + 复杂密码开关（无鉴权，供前端）
 * - GET  /validate          其 400 分支在部署态被 AuthFilter 短路
 * - GET  /me                嵌套 map 每层字母序
 * - PUT  /me/preferences    PATCH 语义合并
 * - POST /change-password   错误分派到三种 details 令牌
 *
 * map 响应：键一律按字母序输出 → LinkedHashMap 按字母序构造。
 *
 * <p>同域拆分：OIDC 四端点在 {@link AuthOidcController}，会话三端点
 * （logout / refresh / switch-tenant）在 {@link AuthSessionController}。</p>
 */
@RestController
@ApiResult
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    /**
     * 登录/注册通用的 email 正则（与常见 validator 的 email 判定一致），
     * 保证 binding 错误判定口径统一。
     */
    static final Pattern GIN_EMAIL = Pattern.compile(
            "^(?:[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+)*"
                    + "|\"(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21\\x23-\\x5b\\x5d-\\x7f]"
                    + "|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])*\")"
                    + "@(?:(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?\\.)+"
                    + "[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?"
                    + "|\\[(?:(?:(2(5[0-5]|[0-4][0-9])|1[0-9][0-9]|[1-9]?[0-9]))\\.){3}"
                    + "(?:(2(5[0-5]|[0-4][0-9])|1[0-9][0-9]|[1-9]?[0-9])"
                    + "|[a-zA-Z0-9-]*[a-zA-Z0-9]:(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21-\\x5a\\x53-\\x7f]"
                    + "|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])+)\\])$");

    final UserService userService;
    final TenantService tenantService;
    private final TenantInvitationReadService invitationReadService;
    private final AuthAccountService accountService;
    private final SystemSettingGateway settingService;
    private final TenantProperties tenantProperties;
    /** 部署形态常量（构建期注入，默认 "standard"）。 */
    @Value("${ragagent.system.edition:standard}")
    private String edition;

    /** 注册模式配置（缺省 self_serve）。 */
    @Value("${ragagent.auth.registration-mode:}")
    private String configuredRegistrationMode;

    public AuthController(UserService userService,
                          TenantService tenantService,
                          TenantInvitationReadService invitationReadService,
                          AuthAccountService accountService,
                          SystemSettingGateway settingService,
                          TenantProperties tenantProperties) {
        this.userService = userService;
        this.tenantService = tenantService;
        this.invitationReadService = invitationReadService;
        this.accountService = accountService;
        this.settingService = settingService;
        this.tenantProperties = tenantProperties;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthLoginRespVo> login(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false) LoginRequest req) {
        log.info("Start user login");

        // 空值由 @NotBlank 拦截；格式与长度沿用 gin binding 语义（正则 + 按码点计数，逐条收集）
        List<String> bindingErrors = new ArrayList<>();
        if (!GIN_EMAIL.matcher(req.email()).matches()) {
            bindingErrors.add(bindingError("Email", "email"));
        }
        if (req.password().codePointCount(0, req.password().length()) < 6) {
            bindingErrors.add(bindingError("Password", "min"));
        }
        if (!bindingErrors.isEmpty()) {
            throw AuthRequestValidator.invalidParams(AuthCode.LOGIN_PARAMS_INVALID,
                    String.join("\n", bindingErrors));
        }

        LoginResult result = userService.login(req);
        if (!result.success()) {
            log.warn("Login failed: {}", result.message());
            throw new BizException(AppError.of(reasonCode(result.reason()), AuthCode.LOGIN_INVALID_CREDENTIALS.httpStatus()));
        }
        log.info("User logged in successfully, email: {}", result.user().getEmail());
        return ResponseEntity.ok(toResponse(result));
    }

    // ── POST /register ─────────────────────────────────────────────────────

    @PostMapping("/register")
    public ResponseEntity<UserInfo> register(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false) RegisterRequest req) {
        // 1) invite_only 门（DB system_settings > cfg > self_serve）
        if ("invite_only".equals(resolveRegistrationMode())) {
            throw BizException.of(AuthCode.REGISTER_INVITE_ONLY, AuthCode.REGISTER_INVITE_ONLY.httpStatus());
        }
        // 2) 格式与长度沿用 gin binding 语义（正则 + 按码点计数，逐条收集）
        List<String> bindingErrors = new ArrayList<>();
        int usernameLen = req.username().codePointCount(0, req.username().length());
        if (usernameLen < 2) {
            bindingErrors.add(bindingError("Username", "min"));
        } else if (usernameLen > 50) {
            bindingErrors.add(bindingError("Username", "max"));
        }
        if (!GIN_EMAIL.matcher(req.email()).matches()) {
            bindingErrors.add(bindingError("Email", "email"));
        }
        if (req.password().codePointCount(0, req.password().length()) < 6) {
            bindingErrors.add(bindingError("Password", "min"));
        }
        if (!bindingErrors.isEmpty()) {
            throw AuthRequestValidator.invalidParams(AuthCode.REGISTER_PARAMS_INVALID,
                    String.join("\n", bindingErrors));
        }
        // 3) 消毒（密码刻意不消毒：SanitizeForLog 会改写控制字符，导致注册成功却登录不上）
        String username = LogSanitizer.sanitize(req.username());
        String email = LogSanitizer.sanitize(req.email());
        // 4) 密码策略（运行时可调：DB system_settings 优先）
        String policyError = PasswordPolicy.validate(req.password(), userService.complexPasswordEnabled());
        if (policyError != null) {
            throw passwordPolicyError(policyError);
        }
        // 5) 注册（租户供应模式服务端决定，不从请求读）
        try {
            var user = userService.register(
                    username, email, req.password(), AuthDefaultTenantMode.resolve(settingService));
            // 返回投影而非实体：passwordHash 不再依赖 @JsonIgnore 兜底，
            // 形状与 /auth/me 一致（UserInfo）
            return ResponseEntity.status(201)
                    .body(UserInfo.from(user, user.isCanAccessAllTenants()));
        } catch (UserService.RegistrationException e) {
            throw registrationError(e);
        }
    }

    // ── POST /auto-setup ───────────────────────────────────────────────────

    @PostMapping("/auto-setup")
    public ResponseEntity<AuthLoginRespVo> autoSetup() {
        if (!"lite".equals(edition)) {
            throw BizException.of(AuthCode.AUTO_SETUP_NOT_LITE, AuthCode.AUTO_SETUP_NOT_LITE.httpStatus());
        }
        final String defaultEmail = "admin@ragagent.local";
        var user = userService.getUserByEmail(defaultEmail);
        if (user == null) {
            byte[] randomBytes = new byte[24];
            new SecureRandom().nextBytes(randomBytes);
            String randomPassword = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
            String randomUsername = "user_" + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(java.util.Arrays.copyOf(randomBytes, 6));
            try {
                userService.register(randomUsername, defaultEmail, randomPassword, "");
            } catch (UserService.RegistrationException e) {
                throw autoSetupError(e);
            }
            user = userService.getUserByEmail(defaultEmail);
            if (user == null) {
                throw BizException.of(AuthCode.AUTO_SETUP_USER_MISSING, AuthCode.AUTO_SETUP_USER_MISSING.httpStatus());
            }
        }
        String[] tokens = generateTokensOr500(user, AuthCode.AUTO_SETUP_FAILED);
        TenantRowView tenant = user.getTenantId() != null && user.getTenantId() > 0
                ? tenantService.getTenantById(user.getTenantId()) : null;
        List<Membership> memberships = List.of(new Membership(
                user.getTenantId() == null ? 0L : user.getTenantId(),
                tenantNameOrEmpty(tenant), TenantRole.OWNER.value()));
        return ResponseEntity.ok(
                AuthAssembler.toLoginVo(buildAuthLoginResponse(user, tenant, memberships, tokens[0], tokens[1])));
    }

    // ── POST /register-by-invite + /invitations/lookup ─────────────────────
    // （均不受 invite_only 门控——token 即授权）

    @PostMapping("/invitations/lookup")
    public ResponseEntity<InvitationLookupRespVo> lookupInvitation(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    InvitationLookupRequest req) {
        String token = UnicodeText.trim(req.token());
        if (token.isEmpty()) {
            throw BizException.of(AuthCode.INVITE_LOOKUP_TOKEN_REQUIRED, AuthCode.INVITE_LOOKUP_TOKEN_REQUIRED.httpStatus());
        }
        var inv = lookupInvitationOr410(token);

        TenantRowView tenant = null;
        try {
            tenant = tenantService.getTenantById(inv.tenantId());
        } catch (RuntimeException e) {
            log.warn("invitations/lookup: tenant {} lookup failed", inv.tenantId(), e);
        }
        InvitationLookupResponse resp = new InvitationLookupResponse(
                inv.tenantId(),
                tenant != null ? tenant.getName() : null,
                inv.role(),
                // 对照 .UTC().Format("2006-01-02T15:04:05Z07:00")：UTC、无小数秒、Z 结尾
                DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                        .format(inv.expiresAt().withOffsetSameInstant(ZoneOffset.UTC)));
        return ResponseEntity.ok(AuthAssembler.toInvitationLookupVo(resp));
    }

    @PostMapping("/register-by-invite")
    public ResponseEntity<AuthLoginRespVo> registerByInvite(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    RegisterByInviteRequest req) {
        List<String> bindingErrors = new ArrayList<>();
        if (!GIN_EMAIL.matcher(req.email()).matches()) {
            bindingErrors.add(bindingError("Email", "email"));
        }
        if (req.password().codePointCount(0, req.password().length()) < 6) {
            bindingErrors.add(bindingError("Password", "min"));
        }
        if (!bindingErrors.isEmpty()) {
            throw AuthRequestValidator.invalidParams(AuthCode.REGISTER_PARAMS_INVALID,
                    String.join("\n", bindingErrors));
        }
        String token = UnicodeText.trim(req.token());
        String email = UnicodeText.trim(req.email()).toLowerCase(Locale.ROOT);
        String username = UnicodeText.trim(req.username());
        if (token.isEmpty() || email.isEmpty() || username.isEmpty() || isBlank(req.password())) {
            throw BizException.of(AuthCode.INVITE_REGISTER_FIELDS_REQUIRED,
                    AuthCode.INVITE_REGISTER_FIELDS_REQUIRED.httpStatus());
        }

        var inv = lookupInvitationOr410(token);

        // 已有账号 → 409（分享链接流程是「新建账号并加入」，不是「老号加入」）
        if (userService.getUserByEmail(email) != null) {
            throw BizException.of(AuthCode.INVITE_EMAIL_ALREADY_EXISTS,
                    AuthCode.INVITE_EMAIL_ALREADY_EXISTS.httpStatus());
        }
        String policyError = PasswordPolicy.validate(req.password(), userService.complexPasswordEnabled());
        if (policyError != null) {
            throw passwordPolicyError(policyError);
        }

        var completedUser = accountService.completeInviteRegistration(
                registerUser(username, email, req.password()), inv.tenantId(), token);

        String[] tokens = generateTokensOr500(completedUser, AuthCode.TOKEN_GENERATION_FAILED);
        TenantRowView tenant = null;
        try {
            tenant = tenantService.getTenantById(inv.tenantId());
        } catch (RuntimeException ignored) {
            // tenantNameOrEmpty 容忍 null，取不到也不让请求失败
        }
        List<Membership> memberships = List.of(
                new Membership(inv.tenantId(), tenantNameOrEmpty(tenant), inv.role()));
        return ResponseEntity.status(201).body(
                AuthAssembler.toLoginVo(buildAuthLoginResponse(completedUser, tenant, memberships, tokens[0], tokens[1])));
    }

    // ── GET /config（无鉴权公共读） ─────────────────────────────────────────

    @GetMapping("/config")
    public ResponseEntity<AuthConfigRespVo> getAuthConfig() {
        return ResponseEntity.ok(AuthAssembler.toAuthConfigVo(new AuthConfigResponse(
                userService.complexPasswordEnabled(), resolveRegistrationMode(), edition)));
    }

    // ── GET /validate ──────────────────────────────────────────────────────
    // 注意：部署态下无/坏 Authorization 头都先被 AuthFilter 以 401 纯文本拒绝，
    // 这里的 400/401 分支在过滤器之后不可达，仅为协议完整性保留。

    @GetMapping("/validate")
    public ResponseEntity<UserInfoVo> validateToken(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        if (authHeader == null || authHeader.isEmpty()) {
            throw BizException.of(AuthCode.AUTH_HEADER_REQUIRED, AuthCode.AUTH_HEADER_REQUIRED.httpStatus());
        }
        String[] tokenParts = authHeader.split(" ", -1); // 全部空格都切
        if (tokenParts.length != 2 || !"Bearer".equals(tokenParts[0])) {
            throw BizException.of(AuthCode.AUTH_HEADER_FORMAT_INVALID,
                    AuthCode.AUTH_HEADER_FORMAT_INVALID.httpStatus());
        }
        ValidatedToken vt;
        try {
            vt = userService.validateToken(tokenParts[1]);
        } catch (TokenValidationException e) {
            throw new BizException(AppError.of(AuthCode.TOKEN_VALIDATION_FAILED, 401)
                    .withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(AuthAssembler.toUserInfoVo(UserInfo.from(vt.user(), vt.user().isCanAccessAllTenants())));
    }

    // ── GET /me ────────────────────────────────────────────────────────────

    @GetMapping("/me")
    public ResponseEntity<CurrentUserRespVo> getCurrentUser() {
        var user = userService.getCurrentUser();
        if (user == null) {
            throw userContextMissing();
        }
        // 取**活动**空间（AuthFilter 按 X-Tenant-ID/JWT claim 解析的），不是用户的主空间
        Long ctxTenant = TenantContext.currentTenantId();
        long activeTenantId = ctxTenant == null ? 0 : ctxTenant;
        if (activeTenantId == 0) {
            activeTenantId = user.getTenantId() == null ? 0 : user.getTenantId();
        }
        TenantRowView tenant = null;
        if (activeTenantId > 0) {
            try {
                tenant = tenantService.getTenantById(activeTenantId);
            } catch (RuntimeException e) {
                // 租户信息取不到不让请求失败
                log.warn("Failed to get tenant info for user {}, tenant ID {}", user.getEmail(), activeTenantId, e);
            }
        }
        UserInfo userInfo = UserInfo.from(user, user.isCanAccessAllTenants());
        List<Membership> memberships = userService.buildLoginMemberships(user, tenant);
        boolean canCreateTenant = user.isCanAccessAllTenants()
                || resolveTenantSelfServiceCreationEnabled();
        boolean autoAcceptInvitation = settingService.getBool("tenant.auto_accept_invitation",
                "RAGAGENT_TENANT_AUTO_ACCEPT_INVITATION", false);

        // preferenceDefaults：browser_search_instructions 随浏览器连接裁撤后已无条目，
        // 保留空 map 以维持响应形状。
        return ResponseEntity.ok(AuthAssembler.toCurrentUserVo(new CurrentUserResponse(
                new UserCapabilities(autoAcceptInvitation, canCreateTenant),
                memberships,
                new LinkedHashMap<>(),
                tenant == null ? null : TenantResponse.from(tenant, contextRoleHasAdmin()),
                tenant == null,
                userInfo)));
    }

    // ── PUT /me/preferences ────────────────────────────────────────────────

    @PutMapping("/me/preferences")
    public ResponseEntity<UserPreferences> updateMyPreferences(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    UpdatePreferencesRequest req) {
        String userId = currentUserIdOr401();
        UserPreferences patch = new UserPreferences();
        patch.setLastActiveTenantId(req.lastActiveTenantId());
        UserPreferences prefs;
        try {
            prefs = userService.updateUserPreferences(userId, patch);
        } catch (UserSessionService.PreferencesException e) {
            throw new BizException(AppError.of(AuthCode.PREFERENCES_UPDATE_FAILED, 400)
                    .withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(prefs);
    }

    // ── POST /change-password ──────────────────────────────────────────────

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(
            @Valid @RejectEmptyBody @NonNullBody @RequestBody(required = false)
                    ChangePasswordRequest req) {
        String userId = currentUserIdOr401();
        try {
            userService.changePassword(userId, req.oldPassword(), req.newPassword());
        } catch (UserService.ChangePasswordException e) {
            switch (e.kind()) {
                case POLICY -> throw new BizException(AppError.of(AuthCode.PASSWORD_CHANGE_POLICY_VIOLATION, 400)
                        .withDetails(PasswordPolicy.DETAIL_PASSWORD_POLICY));
                case INVALID_OLD -> throw new BizException(AppError.of(AuthCode.PASSWORD_INVALID_OLD, 400)
                        .withDetails(PasswordPolicy.DETAIL_INVALID_OLD_PASSWORD));
                case SAME_AS_OLD -> throw new BizException(AppError.of(AuthCode.PASSWORD_SAME_AS_OLD, 400)
                        .withDetails(PasswordPolicy.DETAIL_SAME_PASSWORD));
                default -> throw new BizException(AppError.of(AuthCode.PASSWORD_CHANGE_FAILED, 400)
                        .withDetails(e.getMessage()));
            }
        }
        return ApiResponse.ok();   // 204 退役（空体与「外壳恒存在」冲突）
    }


    // ── 策略解析 ──────────────────────────────────────────────────────────

    /** 注册模式解析：DB system_settings > cfg > self_serve */
    private String resolveRegistrationMode() {
        String def = configuredRegistrationMode == null || configuredRegistrationMode.isBlank()
                ? SystemSettingRegistry.AUTH_REGISTRATION_MODE_DEFAULT
                : configuredRegistrationMode.trim();
        return settingService.getString("auth.registration_mode", "", def);
    }

    /** 自助建租户开关：DB > ENV > cfg(默认 true) */
    private boolean resolveTenantSelfServiceCreationEnabled() {
        return settingService.getBool("tenant.self_service_creation_enabled",
                "RAGAGENT_TENANT_SELF_SERVICE_CREATION_ENABLED",
                tenantProperties.isSelfServiceCreationEnabled());
    }

    // ── 共享辅助 ──────────────────────────────────────────────────────────

    private Object registerUser(String username, String email, String password) {
        try {
            return userService.register(username, email, password,
                    UserService.PROVISIONING_TENANTLESS);
        } catch (UserService.RegistrationException e) {
            throw registrationError(e);
        }
    }

    String currentUserIdOr401() {
        var user = userService.getCurrentUser();
        if (user == null) {
            throw userContextMissing();
        }
        return user.getId();
    }

    InvitationLookupView lookupInvitationOr410(String token) {
        return invitationReadService.lookupView(token);
    }

    String[] generateTokensOr500(Object user, DomainCode code) {
        try {
            return userService.generateTokensFor(user);
        } catch (RuntimeException e) {
            throw new BizException(AppError.of(code, 500).withDetails(e.getMessage()));
        }
    }

    /** 租户名取不到时回落空串。 */
    private static String tenantNameOrEmpty(TenantRowView t) {
        return t == null || t.getName() == null ? "" : t.getName();
    }

    /** 当前上下文角色是否有 Admin 权限（决定秘密字段是否输出）。 */
    private boolean contextRoleHasAdmin() {
        String role = TenantContext.currentRole();
        return TenantRole.fromString(role == null ? "" : role).hasPermission(TenantRole.ADMIN);
    }

    /** login 用的响应组装。 */
    private AuthLoginRespVo toResponse(LoginResult r) {
        return AuthAssembler.toLoginVo(buildAuthLoginResponse(
                r.user(), r.activeTenant(), r.memberships(), r.token(), r.refreshToken()));
    }

    /** 登录失败原因 → 业务码。 */
    private static DomainCode reasonCode(LoginResult.Reason reason) {
        return switch (reason) {
            case INVALID_CREDENTIALS -> AuthCode.LOGIN_INVALID_CREDENTIALS;
            case ACCOUNT_DISABLED -> AuthCode.LOGIN_ACCOUNT_DISABLED;
            case TOKEN_GENERATION_FAILED -> AuthCode.LOGIN_TOKEN_GENERATION_FAILED;
        };
    }

    /** 注册失败 Kind → 业务码（文案由边界渲染；原文留日志）。 */
    private static BizException registrationError(UserService.RegistrationException e) {
        DomainCode code = switch (e.kind()) {
            case MISSING_FIELDS -> AuthCode.REGISTER_MISSING_FIELDS;
            case EMAIL_EXISTS -> AuthCode.REGISTER_EMAIL_EXISTS;
            case USERNAME_EXISTS -> AuthCode.REGISTER_USERNAME_EXISTS;
            case PROVISIONING_INVALID -> AuthCode.REGISTER_PROVISIONING_INVALID;
            case WORKSPACE_CREATE_FAILED -> AuthCode.REGISTER_WORKSPACE_CREATE_FAILED;
            case USER_CREATE_FAILED -> AuthCode.REGISTER_USER_CREATE_FAILED;
            case FINALISE_OWNERSHIP_FAILED -> AuthCode.REGISTER_FINALISE_OWNERSHIP_FAILED;
        };
        return BizException.of(code, 400, e.args());
    }

    /** 注册 / 邀请注册面的密码策略错误（旧对外码 1010）。 */
    private static BizException passwordPolicyError(String policyError) {
        DomainCode code = PasswordPolicy.ERR_PASSWORD_POLICY.equals(policyError)
                ? AuthCode.PASSWORD_POLICY_BASE : AuthCode.PASSWORD_POLICY_COMPLEX;
        return BizException.of(code, AuthCode.PASSWORD_POLICY_BASE.httpStatus());
    }

    private static BizException autoSetupError(UserService.RegistrationException e) {
        throw new BizException(AppError.of(AuthCode.AUTO_SETUP_FAILED, 500).withDetails(e.getMessage()));
    }

    private static BizException userContextMissing() {
        return new BizException(AppError.of(AuthCode.USER_CONTEXT_MISSING, 401)
                .withDetails("user not found in context"));
    }

    static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    AuthLoginResponse buildAuthLoginResponse(Object user,
            TenantRowView activeTenant, List<Membership> memberships, String token, String refreshToken) {
        return AuthAssembler.toAuthLoginResponse(user, activeTenant, memberships, token, refreshToken);
    }

    String bindingError(String field, String tag) {
        return AuthRequestValidator.bindingError(field, tag);
    }

    BizException invalidParams(DomainCode code, String details) {
        return AuthRequestValidator.invalidParams(code, details);
    }


}
