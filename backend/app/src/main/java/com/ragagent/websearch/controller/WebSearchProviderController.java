package com.ragagent.websearch.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import com.ragagent.retrieval.api.WebSearchResult;
import com.ragagent.websearch.api.WebSearchCode;
import com.ragagent.websearch.assembler.WebSearchAssembler;
import com.ragagent.websearch.config.WebSearchProviderParams;
import com.ragagent.websearch.controller.vo.WebSearchErrorBody;
import com.ragagent.websearch.controller.vo.WebSearchProviderRespVo;
import com.ragagent.websearch.controller.vo.WebSearchProviderTypeVo;
import com.ragagent.websearch.controller.vo.WebSearchTestRespVo;
import com.ragagent.websearch.dto.CreateProviderRequest;
import com.ragagent.websearch.dto.TestProviderRequest;
import com.ragagent.websearch.dto.UpdateProviderRequest;
import com.ragagent.websearch.dto.WebSearchProviderResponse;
import com.ragagent.websearch.dto.WebSearchProviderTestTarget;
import com.ragagent.websearch.dto.WebSearchProviderTypes;
import com.ragagent.websearch.provider.EmptyTestResults;
import com.ragagent.websearch.provider.ProviderConfigException;
import com.ragagent.websearch.provider.WebSearchProvider;
import com.ragagent.websearch.provider.WebSearchProviderRegistry;
import com.ragagent.websearch.service.WebSearchProviderService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * web 搜索 provider 管理面（10 条路由；角色门：读 Viewer+ / 写 Admin+）。
 *
 * <p>错误形态分层（逐端点固定形态，不做统一映射）：</p>
 * <ul>
 *   <li>租户缺失 → 401 纯字符串 {@code {"success":false,"error":"unauthorized: workspace context missing"}}
 *       （键字母序 error &lt; success）；</li>
 *   <li>绑定失败 → 400 AppError 信封 code 1000（EOF / validator 原文，多字段按 struct 序
 *       {@code \n} 连接）；</li>
 *   <li>getOwned 404 → **纯字符串** {@code {"error":"web search provider not found","success":false}}；</li>
 *   <li>service 业务失败（create/update/delete-credentials）→ **500** 信封 code 1007 + 原文；</li>
 *   <li>test 端点的测试失败 → **200** 纯字符串 {@code {"error": err.Error(), "success": false}}
 *       （doTestSearch 产的是普通 error，无 AppError 双前缀）。</li>
 * </ul>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/web-search-providers", "/api/open/v1/web-search-providers"})
@Tag(name = "Web Search")
public class WebSearchProviderController {

    private static final Logger log = LoggerFactory.getLogger(WebSearchProviderController.class);

    private final WebSearchProviderService service;
    private final WebSearchProviderRegistry registry;

    public WebSearchProviderController(WebSearchProviderService service,
                                       WebSearchProviderRegistry registry) {
        this.service = service;
        this.registry = registry;
    }

    // ── /types（Viewer+）：静态元数据 ──────────────────────────────────

    @GetMapping("/types")
    public ResponseEntity<List<WebSearchProviderTypeVo>> listProviderTypes() {
        return ResponseEntity.ok(WebSearchAssembler.INSTANCE.toTypeVoList(WebSearchProviderTypes.all()));
    }

    // ── POST /test（Admin+）：原始凭据连通性 ───────────────────────────

    @PostMapping("/test")
    public ResponseEntity<WebSearchTestRespVo> testProviderRaw(
            @NonNullBody @RequestBody @Valid TestProviderRequest request) {
        doTestSearch(request.provider(), paramsOrEmpty(request.parameters()));
        return ResponseEntity.ok(new WebSearchTestRespVo(true));
    }

    // ── CRUD ───────────────────────────────────────────────────────────

    /** 创建请求：name/provider required */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<WebSearchProviderRespVo> createProvider(
            @NonNullBody @RequestBody @Valid CreateProviderRequest request) {
        long tenantId = requireTenant();
        WebSearchProviderResponse created;
        try {
            created = service.createResponse(tenantId, sanitize(request.name()), request.provider(),
                    sanitize(text(request.description())), paramsOrEmpty(request.parameters()),
                    Boolean.TRUE.equals(request.isDefault()), canViewIntegrationSecrets());
        } catch (ProviderConfigException e) {
            // provider 参数校验：信封按业务码渲染，原始英文诊断只进测试端点与日志
            throw BizException.of(e.code(), 500, e.args());
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to create web search provider", e);
            throw BizException.of(WebSearchCode.CREATE_FAILED, 500);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(WebSearchAssembler.INSTANCE.toProviderVo(created));
    }

    @GetMapping
    public ResponseEntity<List<WebSearchProviderRespVo>> listProviders() {
        long tenantId = requireTenant();
        return ResponseEntity.ok(WebSearchAssembler.INSTANCE.toProviderVoList(
                service.listResponses(tenantId, canViewIntegrationSecrets())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<WebSearchProviderRespVo> getProvider(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        WebSearchProviderResponse provider = service.getResponse(
                tenantId, id, canViewIntegrationSecrets());
        if (provider == null) {
            throw notFoundPure(WebSearchCode.NOT_FOUND);
        }
        return ResponseEntity.ok(WebSearchAssembler.INSTANCE.toProviderVo(provider));
    }

    /** 更新请求：无 required 字段；merge 规则见 service。 */
    @PutMapping("/{id}")
    public ResponseEntity<WebSearchProviderRespVo> updateProvider(@PathVariable("id") String id,
            @NonNullBody @RequestBody UpdateProviderRequest request) {
        long tenantId = requireTenant();
        // ownership 检查先于 body 反序列化（未知 id + 坏 body 都是 404）
        if (service.getResponse(tenantId, id, false) == null) {
            throw notFoundPure(WebSearchCode.NOT_FOUND);
        }
        String name = request.name() == null ? null : sanitize(request.name());
        String description = request.description() == null ? null : sanitize(request.description());
        WebSearchProviderResponse updated;
        try {
            updated = service.updateResponse(tenantId, id, name,
                    description, request.parameters(), request.isDefault(), canViewIntegrationSecrets());
        } catch (ProviderConfigException e) {
            throw BizException.of(e.code(), 500, e.args());
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to update web search provider {}", id, e);
            throw BizException.of(WebSearchCode.UPDATE_FAILED, 500);
        }
        if (updated == null) {
            throw notFoundPure(WebSearchCode.NOT_FOUND);
        }
        return ResponseEntity.ok(WebSearchAssembler.INSTANCE.toProviderVo(updated));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteProvider(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        if (service.getResponse(tenantId, id, false) == null) {
            throw notFoundPure(WebSearchCode.NOT_FOUND);
        }
        try {
            service.delete(tenantId, id);
        } catch (RuntimeException e) {
            log.warn("Failed to delete web search provider {}", id, e);
            throw BizException.of(WebSearchCode.DELETE_FAILED, 500);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── POST /{id}/test（Admin+）：已存 provider 连通性 ─────────────────

    @PostMapping("/{id}/test")
    public ResponseEntity<WebSearchTestRespVo> testProviderById(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        WebSearchProviderTestTarget target = service.getTestTarget(tenantId, id);
        if (target == null) {
            throw notFoundPure(WebSearchCode.NOT_FOUND);
        }
        doTestSearch(target.providerType(), target.parameters());
        return ResponseEntity.ok(new WebSearchTestRespVo(true));
    }

    // ── 内部辅助 ───────────────────────────────────────────────────────

    /**
     * 连通性测试：创建 provider → {@code search("test", 1, false)} → 空结果 →
     * EmptyTestResultsError 文案；三支失败均以 200 纯字符串输出（{@link TestFailure}）。
     * 真实出站受本部署 SSRF 白名单约束（白名单外目标在触网前
     * 即拒，错误原文经 TestFailure 200 输出）。
     */
    private void doTestSearch(String providerType, WebSearchProviderParams params) {
        log.info("[WebSearch][Test] testing provider type={}", providerType);
        WebSearchProvider provider;
        try {
            provider = registry.createProvider(providerType, params);
        } catch (RuntimeException e) {
            log.warn("[WebSearch][Test] failed to create provider", e);
            throw new TestFailure("failed to create provider: " + messageOf(e));
        }
        List<WebSearchResult> results;
        try {
            results = provider.search("test", 1, false);
        } catch (RuntimeException e) {
            log.warn("[WebSearch][Test] search failed", e);
            throw new TestFailure(messageOf(e));
        }
        if (results == null || results.isEmpty()) {
            String message = EmptyTestResults.emptyTestResultsError(providerType, provider).getMessage();
            log.warn("[WebSearch][Test] {}", message);
            throw new TestFailure(message);
        }
        log.info("[WebSearch][Test] succeeded: type={}, results={}", providerType, results.size());
    }

    private static String messageOf(RuntimeException e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** test 端点的失败形态：200 纯字符串（不走全局异常的信封） */
    public static class TestFailure extends RuntimeException {
        public TestFailure(String message) {
            super(message);
        }
    }

    /** getOwned 的 404 是纯字符串形态（不走全局错误信封），文案按业务码渲染。 */
    public static class PureNotFound extends RuntimeException {
        private final WebSearchCode code;

        public PureNotFound(WebSearchCode code) {
            super(code.messageKey());
            this.code = code;
        }

        WebSearchCode code() {
            return code;
        }
    }

    private static PureNotFound notFoundPure(WebSearchCode code) {
        return new PureNotFound(code);
    }

    private static long requireTenant() {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId == 0) {
            throw new TenantMissing();
        }
        return tenantId;
    }

    /** 租户缺失：401 纯字符串（非全局错误信封） */
    public static class TenantMissing extends RuntimeException {
    }

    /** 可见凭据：Admin+，或持有全量/管理租户设置能力的 API key */
    static boolean canViewIntegrationSecrets() {
        if (TenantRole.fromString(TenantContext.currentRole()).hasPermission(TenantRole.ADMIN)) {
            return true;
        }
        if (!APIKeyScopeContext.present()) {
            return false;
        }
        TenantAPIKeyScope scope = APIKeyScopeContext.current();
        if (scope == null) {
            return false;
        }
        return scope.fullAccess() || scope.hasCapability("manage_tenant_settings");
    }

    static WebSearchProviderParams paramsOrEmpty(WebSearchProviderParams params) {
        return params == null ? new WebSearchProviderParams() : params;
    }

    /** 缺省字符串（默认空串）。 */
    static String text(String value) {
        return value == null ? "" : value;
    }

    /** 日志安全脱敏（换行/制表符→空格、去控制字符）——结果同时是**存储值** */
    static String sanitize(String input) {
        if (input == null || input.isEmpty()) {
            return input == null ? "" : "";
        }
        String s = input.replace("\n", " ").replace("\r", " ").replace("\t", " ");
        StringBuilder b = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            if (cp >= 32) {
                b.appendCodePoint(cp);
            }
        });
        return b.toString();
    }

    // ── 本控制器私有的错误形态（不进全局信封） ──

    @ExceptionHandler(PureNotFound.class)
    public ResponseEntity<WebSearchErrorBody> handlePureNotFound(PureNotFound e, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new WebSearchErrorBody(StaticErrorRenderer.render(e.code(), request)));
    }

    @ExceptionHandler(TenantMissing.class)
    public ResponseEntity<WebSearchErrorBody> handleTenantMissing(HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new WebSearchErrorBody(StaticErrorRenderer.render(
                        WebSearchCode.TENANT_MISSING, request)));
    }

    @ExceptionHandler(TestFailure.class)
    public ResponseEntity<WebSearchErrorBody> handleTestFailure(TestFailure e) {
        return ResponseEntity.ok(new WebSearchErrorBody(e.getMessage()));
    }
}
