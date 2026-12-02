package com.ragagent.agentmanagement.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentChannelCleaner;
import com.ragagent.agentmanagement.api.AgentConfigJson;
import com.ragagent.agentmanagement.api.AgentManagementCode;
import com.ragagent.agentmanagement.api.AgentSuggestionPort;
import com.ragagent.agentmanagement.api.TagScope;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.dto.CustomAgentResult;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.agentmanagement.service.builtin.BuiltinAgentRegistry;
import com.ragagent.auth.api.AuthUserView;
import com.ragagent.auth.api.UserLookupPort;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * agents CRUD 家族 service。
 *
 * <p>降级路径（均不在 golden 场景内，报告与测试注释均有声明）：</p>
 * <ul>
 *   <li>suggested-questions 的 wiki fallback 未实现（见 HANDOFF 11.1 第 6 条）。</li>
 *   <li>kb_selection_mode=all 的能力过滤只实现 quick-answer 的 vector/keyword any-of
 *       基础面，allowed_tools→capability 派生表未实现（见 HANDOFF 11.1 第 7 条）。</li>
 * </ul>
 */
@Service
public class CustomAgentService implements AgentSuggestionPort {


    private final CustomAgentRepository agentRepo;
    private final UserLookupPort userLookup;
    private final BuiltinAgentRegistry registry;
    private final AgentReadService agentRead;
    private final AgentSuggestedQuestions suggestedQuestions;
    /**
     * IM 渠道清理。ObjectProvider 延迟解析：实现方（{@code ImTurnOrchestrator}）直接依赖本类
     * （其字段 agentService），构造期硬注入会成环。
     *
     * <p>收的是 {@link AgentChannelCleaner} 端口而非 {@code im.service.ImTurnOrchestrator}
     * ——agent 在拓扑序上位于 im 之前，直连即成回边。</p>
     */
    private final org.springframework.beans.factory.ObjectProvider<
            AgentChannelCleaner> agentChannelCleanerProvider;

    public CustomAgentService(CustomAgentRepository agentRepo,
            UserLookupPort userLookup,
            BuiltinAgentRegistry registry,
            AgentReadService agentRead,
            AgentSuggestedQuestions suggestedQuestions,
            org.springframework.beans.factory.ObjectProvider<
                    AgentChannelCleaner> agentChannelCleanerProvider) {
        this.agentRepo = agentRepo;
        this.userLookup = userLookup;
        this.registry = registry;
        this.agentRead = agentRead;
        this.suggestedQuestions = suggestedQuestions;
        this.agentChannelCleanerProvider = agentChannelCleanerProvider;
    }

    static long tenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }

    /** 外部 agent 键（内建键或数字字符串）→ 内部 bigint 主键。 */
    static Long internalAgentId(String id) {
        Long builtin = BuiltinAgentRegistry.numericId(id);
        return builtin != null ? builtin : IdCodec.required(id, "agentId");
    }

    /** 当前登录用户的 bigint ID；合成/非数字主体写 NULL（不落库）。 */
    static Long currentUserNumericId() {
        String uid = TenantContext.currentUserId();
        if (uid == null || uid.isEmpty() || AgentSuggestedQuestions.isSyntheticUserId(uid)) {
            return null;
        }
        try {
            return IdCodec.optional(uid, "userId");
        } catch (BizException e) {
            return null;
        }
    }

    /** 内部行 → 外部 agent 键：内建行回 {@code builtin-*}，自定义行回十进制字符串。 */
    public static String externalAgentId(CustomAgentEntity row) {
        if (row == null) {
            return "";
        }
        if (row.isBuiltin() && row.getId() != null) {
            String key = BuiltinAgentRegistry.externalId(row.getId());
            if (key != null) {
                return key;
            }
        }
        return IdCodec.format(row.getId());
    }

    /**
     * 归属校验（写路由共用）：行存在且非 Admin+ 且非创建者 → 403；
     * 行不存在时放行，由后续 handler 出 404。
     */
    public void requireOwnedOrAdmin(String id) {
        String role = TenantContext.currentRole();
        boolean admin = TenantRole.fromString(role == null ? "" : role)
                .hasPermission(TenantRole.ADMIN);
        if (admin) {
            return;
        }
        CustomAgentEntity row = agentRepo.getByIdAndTenant(internalAgentId(id), tenantId());
        if (row != null) {
            Long creator = row.getCreatedBy();
            Long uid = currentUserNumericId();
            if (creator == null || !Objects.equals(creator, uid)) {
                throw BizException.of(AgentManagementCode.OWNERSHIP_REQUIRED, 403);
            }
        }
    }

    // ── 查询 ──

    /** 查询单个 agent（内建优先 DB，回落注册表）。config 树已补默认。 */
    public CustomAgentResult getAgentById(String id, String locale) {
        return agentRead.getAgentById(id, locale);
    }

    /**
     * 列表组装：DB 行（created_at DESC）→ 内建固定序在前（DB 行优先，本地化覆盖）→
     * 非内建按库序 → creator 筛选 → disabled_own_agent_ids → creator_name 回填。
     */
    public ListResult listAgents(String creatorFilter, String locale) {
        long tenant = tenantId();
        List<CustomAgentEntity> all = agentRepo.listByTenant(tenant);
        Set<String> builtinInDb = new HashSet<>();
        List<CustomAgentResult> prepared = new ArrayList<>();
        for (CustomAgentEntity row : all) {
            ObjectNode cfg = AgentConfigJson.ensureDefaults(AgentSuggestedQuestions.parse(row.getConfig()));
            if (row.isBuiltin()) {
                String externalId = externalAgentId(row);
                builtinInDb.add(externalId);
                agentRead.applyLocalization(externalId, row, locale);
            }
            prepared.add(new CustomAgentResult(row, cfg));
        }
        List<CustomAgentResult> result = new ArrayList<>();
        for (String builtinId : registry.orderedIds()) {
            if (builtinInDb.contains(builtinId)) {
                prepared.stream().filter(r -> externalAgentId(r.row()).equals(builtinId))
                        .findFirst().ifPresent(result::add);
            } else {
                ObjectNode built = registry.builtinAgentConfig(builtinId, locale);
                if (built != null) {
                    result.add(agentRead.virtualAgent(built, builtinId, tenant, true));
                }
            }
        }
        for (CustomAgentResult r : prepared) {
            if (!r.row().isBuiltin()) {
                result.add(r);
            }
        }

        // creator=mine/others 筛选（内建恒保留；created_by 缺失的行被丢弃）
        if ("mine".equals(creatorFilter) || "others".equals(creatorFilter)) {
            Long caller = currentUserNumericId();
            List<CustomAgentResult> filtered = new ArrayList<>();
            for (CustomAgentResult r : result) {
                if (r.row().isBuiltin()) {
                    filtered.add(r);
                    continue;
                }
                Long by = r.row().getCreatedBy();
                if (by == null) {
                    continue;
                }
                if ("mine".equals(creatorFilter) && Objects.equals(by, caller)) {
                    filtered.add(r);
                } else if ("others".equals(creatorFilter) && !Objects.equals(by, caller)) {
                    filtered.add(r);
                }
            }
            result = filtered;
        }

        // disabled_own_agent_ids 随空间分享裁撤：恒空列表（信封键保留以稳契约）
        enrichCreatorNames(result);
        return new ListResult(result, List.of());
    }

    public record ListResult(List<CustomAgentResult> agents, List<String> disabledOwnIds) {}

    /** 批量回填 creator_name：内建/空 created_by 跳过，命中用户则 username（回落 email）。 */
    private void enrichCreatorNames(List<CustomAgentResult> agents) {
        Set<String> ids = new HashSet<>();
        for (CustomAgentResult r : agents) {
            if (!r.row().isBuiltin() && r.row().getCreatedBy() != null) {
                ids.add(IdCodec.format(r.row().getCreatedBy()));
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        Map<String, AuthUserView> users;
        try {
            users = userLookup.byIds(new ArrayList<>(ids));
        } catch (Exception e) {
            return; // 查询失败静默跳过回填
        }
        for (CustomAgentResult r : agents) {
            if (r.row().isBuiltin() || r.row().getCreatedBy() == null) {
                continue;
            }
            AuthUserView u = users.get(IdCodec.format(r.row().getCreatedBy()));
            if (u == null) {
                continue;
            }
            String name = u.username() != null && !u.username().isEmpty()
                    ? u.username() : (u.email() == null ? "" : u.email());
            r.row().setCreatorName(name);
        }
    }

    // ── 写路径 ──

    /** 创建 agent（service 校验 + 落库；config 已补默认）。 */
    public CustomAgentResult createAgent(String name, String description, String avatar, ObjectNode config) {
        if (name == null || name.trim().isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_NAME_REQUIRED, 400);
        }
        CustomAgentEntity agent = new CustomAgentEntity();
        agent.setId(IdWorker.getId());
        agent.setName(name);
        agent.setDescription(description == null ? "" : description);
        agent.setAvatar(avatar == null ? "" : avatar);
        agent.setTenantId(tenantId());
        agent.setCreatedBy(currentUserNumericId());
        OffsetDateTime now = OffsetDateTime.now();
        agent.setCreatedAt(now);
        agent.setUpdatedAt(now);
        agent.setBuiltin(false);
        if (config.path("agentMode").asText("").isEmpty()) {
            config.put("agentMode", "quick-answer");
        }
        AgentConfigJson.ensureDefaults(config);
        AgentConfigJson.SuggestionError err = AgentConfigJson.validateSuggestions(config);
        if (err != null) {
            throw BizException.of(err.code(), 400, err.args());
        }
        agent.setConfig(config.toString());
        agentRepo.insertAgent(agent);
        return new CustomAgentResult(agent, config);
    }

    /** 更新 agent（含内建 config-only 更新分支）。 */
    public CustomAgentResult updateAgent(String id, String name, String description, String avatar,
            ObjectNode config, String locale) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_ID_REQUIRED_LOWER, 400);
        }
        long tenant = tenantId();
        if (BuiltinAgentRegistry.isBuiltinAgentId(id)) {
            return updateBuiltinAgent(id, config, tenant);
        }
        CustomAgentEntity existing = agentRepo.getByIdAndTenant(internalAgentId(id), tenant);
        if (existing == null) {
            throw BizException.of(AgentManagementCode.AGENT_NOT_FOUND, 404);
        }
        if (existing.isBuiltin()) {
            throw BizException.of(AgentManagementCode.BUILTIN_MODIFY_DENIED, 403);
        }
        if (name == null || name.trim().isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_NAME_REQUIRED, 400);
        }
        existing.setName(name);
        existing.setDescription(description == null ? "" : description);
        existing.setAvatar(avatar == null ? "" : avatar);
        existing.setUpdatedAt(OffsetDateTime.now());
        return persistWithDefaults(existing, config, false);
    }

    /** 更新内建 agent：只更新 config，保留 DB 基础信息；无行则创建。 */
    private CustomAgentResult updateBuiltinAgent(String id, ObjectNode config, long tenant) {
        BuiltinAgentRegistry.Entry entry = registry.entry(id);
        if (entry == null) {
            throw BizException.of(AgentManagementCode.AGENT_NOT_FOUND, 404);
        }
        CustomAgentEntity existing = agentRepo.getByIdAndTenant(BuiltinAgentRegistry.numericId(id), tenant);
        if (existing != null) {
            existing.setUpdatedAt(OffsetDateTime.now());
            CustomAgentResult r = persistWithDefaults(existing, config, false);
            agentRead.applyLocalization(id, existing, AgentSuggestedQuestions.currentLocale());
            return r;
        }
        // 无 DB 行 → 创建（基础信息取 YAML default locale，config 来自请求）
        String[] dflt = registry.resolveI18n(entry, "");
        CustomAgentEntity created = new CustomAgentEntity();
        created.setId(BuiltinAgentRegistry.numericId(id));
        created.setName(dflt[0]);
        created.setDescription(dflt[1]);
        created.setAvatar(entry.avatar());
        created.setBuiltin(true);
        created.setTenantId(tenant);
        created.setCreatedBy(null);
        created.setCreatedAt(OffsetDateTime.now());
        created.setUpdatedAt(OffsetDateTime.now());
        CustomAgentResult r = persistWithDefaults(created, config, true);
        agentRead.applyLocalization(id, created, AgentSuggestedQuestions.currentLocale());
        return r;
    }

    /** 补默认 + 校验 + 落库（三处重复段的合并位）。 */
    private CustomAgentResult persistWithDefaults(CustomAgentEntity entity, ObjectNode config, boolean insert) {
        AgentConfigJson.ensureDefaults(config);
        AgentConfigJson.SuggestionError err = AgentConfigJson.validateSuggestions(config);
        if (err != null) {
            throw BizException.of(err.code(), 400, err.args());
        }
        entity.setConfig(config.toString());
        if (insert) {
            agentRepo.insertAgent(entity);
        } else {
            agentRepo.updateAgent(entity);
        }
        return new CustomAgentResult(entity, config);
    }

    /** 删除 agent（软删；im 渠道清理随后执行，容器缺端口实现时跳过）。 */
    public void deleteAgent(String id) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_ID_REQUIRED_LOWER, 400);
        }
        if (BuiltinAgentRegistry.isBuiltinAgentId(id)) {
            throw BizException.of(AgentManagementCode.BUILTIN_DELETE_DENIED, 403);
        }
        long tenant = tenantId();
        CustomAgentEntity existing = agentRepo.getByIdAndTenant(internalAgentId(id), tenant);
        if (existing == null) {
            throw BizException.of(AgentManagementCode.AGENT_NOT_FOUND, 404);
        }
        if (existing.isBuiltin()) {
            throw BizException.of(AgentManagementCode.BUILTIN_DELETE_DENIED, 403);
        }
        agentRepo.softDelete(internalAgentId(id), tenant);

        // 软删该 agent 的全部 IM 渠道并停止运行中的适配器，
        // 避免概览列表与运行中的适配器比 agent 活得更久。
        AgentChannelCleaner cleaner = agentChannelCleanerProvider.getIfAvailable();
        if (cleaner != null) {
            cleaner.deleteChannelsByAgent(id, tenant);
        }
    }

    /** 复制 agent：config 深拷贝、名字 + " (副本)"、归属当前调用者。 */
    public CustomAgentResult copyAgent(String id, String locale) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_ID_REQUIRED_LOWER, 400);
        }
        CustomAgentResult source = getAgentById(id, locale);
        CustomAgentEntity created = new CustomAgentEntity();
        created.setId(IdWorker.getId());
        created.setName(source.row().getName() + " (副本)");
        created.setDescription(source.row().getDescription());
        created.setAvatar(source.row().getAvatar());
        created.setBuiltin(false);
        created.setTenantId(tenantId());
        created.setConfig(source.config().toString());
        created.setCreatedAt(OffsetDateTime.now());
        created.setUpdatedAt(OffsetDateTime.now());
        created.setCreatedBy(currentUserNumericId());
        ObjectNode cfg = (ObjectNode) source.config().deepCopy();
        AgentConfigJson.ensureDefaults(cfg);
        agentRepo.insertAgent(created);
        return new CustomAgentResult(created, cfg);
    }

    // ── suggested-questions(委托) ──

    public ArrayNode getSuggestedQuestions(String agentId, List<String> kbIds,
            List<String> knowledgeIds, List<TagScope> tagScopes, int limit,
            String locale) {
        return suggestedQuestions.getSuggestedQuestions(agentId, kbIds, knowledgeIds, tagScopes, limit,
                locale);
    }

    @Override
    public String knowledgeSuggestedQuestions(String agentId, List<String> knowledgeBaseIds,
                                             List<String> knowledgeIds, List<TagScope> tagScopes,
                                             int limit, String locale) {
        return getKnowledgeSuggestedQuestions(agentId, knowledgeBaseIds, knowledgeIds, tagScopes,
                limit, locale).toString();
    }

    public ArrayNode getKnowledgeSuggestedQuestions(String agentId, List<String> kbIds,
            List<String> knowledgeIds, List<TagScope> tagScopes, int limit,
            String locale) {
        return suggestedQuestions.getKnowledgeSuggestedQuestions(agentId, kbIds, knowledgeIds, tagScopes,
                limit, locale);
    }
}
