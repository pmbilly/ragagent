package com.ragagent.session.service.tool;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agenttools.web.WebFetchTool;
import com.ragagent.agenttools.web.WebSearchTool;
import com.ragagent.auth.api.WebSearchConfig;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.websearch.api.ToolPageFetcher;
import com.ragagent.websearch.api.WebSearchExecutor;
import org.springframework.stereotype.Component;

/**
 * {@code AgentToolBackends} 的**web 工具簇**：web_search（agent 配置的
 * maxResults/providerID + 租户 WebSearchConfig 捕获）与 web_fetch 的构造、
 * 以及 web_search 执行后端到 {@link WebSearchExecutor} 的桥接。
 */
@Component
final class AgentToolWebBackends {

    private final WebSearchExecutor webSearchExecutor;
    private final TenantConfigLookup tenantService;
    private final ToolPageFetcher toolPageFetcher;

    AgentToolWebBackends(WebSearchExecutor webSearchExecutor,
                         TenantConfigLookup tenantService,
                         ToolPageFetcher toolPageFetcher) {
        this.webSearchExecutor = webSearchExecutor;
        this.tenantService = tenantService;
        this.toolPageFetcher = toolPageFetcher;
    }

    /**
     * web 工具的构造面：web_search 收 agent 配置的
     * maxResults/providerID，web_fetch 直构造无参。
     * 租户的 WebSearchConfig 在装配期捕获——执行期从上下文取租户 id，
     * 同一回合内取值等价；tenantId 留在执行期读（==0 拒绝）。
     */
    public AgentTool createWebTool(String toolName,
            int webSearchMaxResults, String webSearchProviderId) {
        return switch (toolName) {
            case ToolDefinitions.TOOL_WEB_SEARCH -> new WebSearchTool(
                    webSearchBackend(), webSearchMaxResults, webSearchProviderId,
                    AgentToolBackends.currentTenantId(), loadTenantWebSearchConfig(),
                    toolPageFetcher);
            case ToolDefinitions.TOOL_WEB_FETCH -> new WebFetchTool(toolPageFetcher);
            default -> null;
        };
    }

    /** 执行后端：委托引擎侧执行端口（请求→执行配置的转换在 websearch 域适配器）。 */
    public WebSearchTool.WebSearchBackend webSearchBackend() {
        return webSearchExecutor::search;
    }

    /**
     * 读租户的联网搜索配置并做有效性归一化：
     * 租户行缺失/无配置 → null（工具侧落 DefaultWebSearchConfig 缺省）。
     * 归一化（applyEffective）：maxResults≤0→10、
     * blacklist null→[]。
     */
    private WebSearchConfig loadTenantWebSearchConfig() {
        Long tid = TenantContext.currentTenantId();
        if (tid == null || tid == 0) {
            return null;
        }
        try {
            JsonNode webSearch = JsonMappers.toJsonNode(tenantService.webSearchConfig(tid));
            if (webSearch == null || webSearch.isNull()) {
                return null;
            }
            WebSearchConfig cfg = AgentToolBackends.JSON.treeToValue(webSearch, WebSearchConfig.class);
            cfg.applyEffective();
            return cfg;
        } catch (RuntimeException | JacksonException e) {
            // 租户/配置不可得即走缺省
            return null;
        }
    }
}
