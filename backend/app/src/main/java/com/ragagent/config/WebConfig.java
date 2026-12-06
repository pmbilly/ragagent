package com.ragagent.config;


import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ragagent.auth.apikey.controller.filter.APIKeyAuthChannel;
import com.ragagent.auth.apikey.controller.filter.APIKeyScopeCleanupFilter;
import com.ragagent.auth.apikey.controller.filter.AllowFileServeAPIKeyInterceptor;
import com.ragagent.auth.apikey.controller.filter.DenyAPIKeyPrincipalInterceptor;
import com.ragagent.auth.apikey.service.TenantAPIKeyService;
import com.ragagent.auth.controller.filter.AuthFilter;
import com.ragagent.auth.controller.filter.WsAuthService;
import com.ragagent.auth.service.account.UserService;
import com.ragagent.auth.system.service.DeploymentCapabilitiesHolder;
import com.ragagent.channel.support.EmbedChatBodyResolver;
import com.ragagent.config.route.RoutePolicyInterceptor;
import com.ragagent.framework.config.DeploymentProperties;
import com.ragagent.framework.config.SecurityHeaderProperties;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tracing.langfuse.LangfuseHttpInterceptor;
import com.ragagent.framework.web.ApiResultInterceptor;
import com.ragagent.framework.web.RequestIdFilter;
import com.ragagent.framework.web.SecurityHeadersFilter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 全局装配顺序：CORS → 安全头 → RequestID → Auth（认证走 servlet filter）。
 * 错误处理由 GlobalExceptionHandler + Spring 默认错误机制承担，
 * 响应契约由 golden 测试锁定。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    /**
     * MVC 侧 mapper 与 {@link JsonMappers#lenient()} 同口径：契约 mixin、宽松读策略、
     * 时间按 ISO-8601 而非 epoch 输出。
     *
     * <p>只挂 customizer 而不自建 {@code ObjectMapper} bean —— 保留 Boot 的默认装配
     * （{@code ParameterNamesModule}、{@code spring.jackson.*}），避免 MVC 与业务注入
     * 拿到两份行为不同的 mapper。</p>
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer contractJsonCustomizer() {
        return builder -> builder
                .modulesToInstall(JsonMappers.contractModules().toArray(new com.fasterxml.jackson.databind.Module[0]))
                .featuresToDisable(
                        DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private final TenantProperties tenantProperties;
    private final RoutePolicyInterceptor routePolicyInterceptor;

    public WebConfig(TenantProperties tenantProperties, RoutePolicyInterceptor routePolicyInterceptor) {
        this.tenantProperties = tenantProperties;
        this.routePolicyInterceptor = routePolicyInterceptor;
    }

    /**
     * CORS：通配 Origin、显式头清单、MaxAge 12h。
     * 通配 Origin 与 allowCredentials(true) 并存是已知收紧点，登记在交接文档的已知缺口表。
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Origin", "Content-Type", "Accept", "Authorization", "X-API-Key",
                "X-Request-ID", "X-Tenant-ID", "X-Embed-Session",
                "X-External-User-ID", "X-External-User-Token"));
        config.setExposedHeaders(List.of("Content-Length", "Access-Control-Allow-Origin"));
        config.setAllowCredentials(true);
        config.setMaxAge(12L * 3600);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilter() {
        FilterRegistrationBean<CorsFilter> bean = new FilterRegistrationBean<>(new CorsFilter(corsConfigurationSource()));
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return bean;
    }

    /** 全局安全响应头：CORS 之后、认证之前，认证短路写 401 的响应同样带头。 */
    @Bean
    public FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter(SecurityHeaderProperties properties) {
        FilterRegistrationBean<SecurityHeadersFilter> bean =
                new FilterRegistrationBean<>(new SecurityHeadersFilter(properties.isEnabled()));
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
        bean.addUrlPatterns("/*");
        return bean;
    }

    @Bean
    public FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        FilterRegistrationBean<RequestIdFilter> bean = new FilterRegistrationBean<>(new RequestIdFilter());
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        bean.addUrlPatterns("/*");
        return bean;
    }

    /** 认证过滤器（全局，覆盖 /*）。JWT 认证装配链在
     *  {@link com.ragagent.auth.controller.filter.WsAuthService}（@Component），
     *  本过滤器只组装三通道分派。 */
    @Bean
    public FilterRegistrationBean<AuthFilter> authFilter(UserService userService,
                                                         WsAuthService wsAuthSupport,
                                                         APIKeyAuthChannel apiKeyAuthChannel) {
        FilterRegistrationBean<AuthFilter> bean =
                new FilterRegistrationBean<>(new AuthFilter(userService, wsAuthSupport,
                        apiKeyAuthChannel));
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        bean.addUrlPatterns("/*");
        return bean;
    }

    /**
     * 清理 API Key 作用域 ThreadLocal。Servlet 线程池会复用线程，
     * 不清理会让后续的 JWT 请求被误判成 API Key 主体。
     */
    @Bean
    public FilterRegistrationBean<APIKeyScopeCleanupFilter> apiKeyScopeCleanupFilter() {
        FilterRegistrationBean<APIKeyScopeCleanupFilter> bean =
                new FilterRegistrationBean<>(new APIKeyScopeCleanupFilter());
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 15);
        bean.addUrlPatterns("/*");
        return bean;
    }

    /**
     * 拦截器链装配。拦截器运行在 servlet filter（Auth）之后、controller 之前；
     * 生效顺序由 order() 决定：ApiResult(-100，信封打标) → APIKeyGate(-1，能力维度) →
     * AllowFileServe / DenyAPIKey / rbac（同 0，按登记序）→ Langfuse(10)。
     * RBAC 角色下限矩阵本身在 {@link com.ragagent.config.route.RoutePolicyWiring} 登记
     * （登记顺序即语义：静态段规则先于 /{id} 通配，首个命中生效）。
     */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new EmbedChatBodyResolver());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 角色下限 + API-Key 能力维度的统一守卫：规则矩阵集中在 RoutePolicyWiring 装配。

        // /files 与 KB 图片代理的 API-Key 自带守卫——这两个路由不在 /api/v1 组的门禁下，
        // KB 受限 Key 拒绝、full-access 与 retrieve 放行，JWT 直通。
        // 注册先于 rbac（守卫链序：API-Key 守卫 → Viewer）。
        registry.addInterceptor(new AllowFileServeAPIKeyInterceptor())
                .addPathPatterns("/files", "/api/v1/knowledge-bases/*/files",
                        "/api/admin/v1/knowledge-bases/*/files",
                        "/api/open/v1/knowledge-bases/*/files")
                .order(0);
        // presigned-preview 的 DenyAPIKeyPrincipal（角色门禁对 Key 短路，须显式拒绝 Key）。
        registry.addInterceptor(new DenyAPIKeyPrincipalInterceptor())
                .addPathPatterns("/api/v1/files/presigned-preview")
                .order(0);

        registry.addInterceptor(routePolicyInterceptor).addPathPatterns(routePolicyPatterns());
        // chunks/messages/faq/knowledge-chat/agent-chat/knowledge-search 六个前缀
        // 在 addRule 中已有规则（chunks 读组、faq/import/progress、chat 三入口），拦截器覆盖这些前缀。
        // im 的 engine 级回调路由（/api/v1/im/callback/**）刻意不在清单：注册在 Auth 之前、无 RBAC。

        // langfuse 请求级 trace。链序 Auth → langfuse → Audit。order=10 排在门禁之后：
        // 被 RBAC/API-Key 拒绝的请求不产生 trace（langfuse 在 Auth 的下游）。
        // 统一响应外壳打标：order=-100 ⇒ 先于 API-Key / RBAC 门禁运行 ⇒
        // 被门禁拒绝的 @ApiResult 路由同样拿到新错误形态（{code,message,data}）。
        // 约定见 docs/api/README.md。
        registry.addInterceptor(new ApiResultInterceptor())
                .addPathPatterns(envelopedPatterns())
                .order(-100);

        registry.addInterceptor(new LangfuseHttpInterceptor())
                .addPathPatterns(envelopedPatterns())
                .order(10);
    }

    /**
     * 门禁覆盖面：三组全部入内（admin／open 组随域迁移逐前缀生效；visitor 组仍按
     * 旧前缀清单覆盖待迁移路由，防止把无规则的存量路由变成 default-deny 回归）。
     * 装配级测试断言本清单包含三组，证明三组真的进入拦截器 pattern。
     */
    public static List<String> routePolicyPatterns() {
        List<String> patterns = new ArrayList<>(List.of(
                "/api/admin/v1/**",
                "/api/open/v1/**",
                "/api/v1/sessions/**",
                "/api/v1/messages/**",
                "/api/v1/models/**",
                "/api/v1/knowledge-bases/**", "/api/v1/knowledge/**",
                "/api/v1/chunks/**", "/api/v1/faq/**",
                "/api/v1/knowledge-chat/**", "/api/v1/agent-chat/**", "/api/v1/knowledge-search",
                "/api/v1/mcp-services/**", "/api/v1/agent/**", "/api/v1/knowledgebase/**",
                "/api/v1/tenants/**", "/api/v1/system/**", "/api/v1/memory/**",
                "/api/v1/datasource/**",
                "/api/v1/web-search-providers/**", "/api/v1/web-search/**",
                "/api/v1/vector-stores/**", "/api/v1/storage-backends/**",
                "/api/v1/user/favorites/**", "/api/v1/chunker/**",
                "/api/v1/skills/**",
                "/api/v1/agents/**",
                "/api/v1/initialization/**", "/api/v1/site/**", "/api/v1/avatars/**",
                "/api/v1/embed-channels/**", "/api/v1/im-channels/**", "/api/v1/wechat/**",
                // presigned-preview 的 ADMIN 规则要有 pattern 才能命中；
                // presigned 与 preview 的 GET/HEAD 也流经本拦截器，但无规则即放行
                //（两条路由在引擎根注册、无 RBAC 中间件）。
                "/api/v1/files/**"));
        return patterns;
    }

    /** 外壳与 Langfuse 的覆盖面：同样三组（callback／文件／SSE 的例外由各域处理）。 */
    public static List<String> envelopedPatterns() {
        return List.of("/api/v1/**", "/api/admin/v1/**", "/api/open/v1/**");
    }

    /**
     * GET /system/capabilities 的启动快照：以"模块是否已注册"表达部署能力。
     * organizations 不在当前部署面；这是**部署状态**而非代码契约，各部署按各自状态断言。
     */
    @org.springframework.context.annotation.Bean
    public DeploymentCapabilitiesHolder deploymentCapabilitiesHolder(
            TenantAPIKeyService apiKeyService,
            DeploymentProperties deploymentProperties) {
        var holder = new DeploymentCapabilitiesHolder(deploymentProperties);
        holder.bind(
                /* agents */ true, // agents 家族路由已登记
                /* im */ true, // im 渠道 CRUD 面已登记
                /* embed */ true, // embed 渠道管理/公开面已登记
                /* api */ apiKeyService != null,
                /* mcp */ true,
                /* webSearch */ true,
                /* vectorStore */ true,
                /* storage */ true);
        return holder;
    }
}
