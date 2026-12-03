package com.ragagent.agentmanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.model.api.ModelReferenceProvider;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@link ModelReferenceProvider} 的 agentmanagement 实现：智能体配置的模型绑定。
 *
 * <p>配置树键名是 Java 字段名（camel），与旧 {@code ModelService.agentBindings} 一致。
 * 排序按 {@code name ASC, id ASC}，不沿用 Mapper 的 created_at 序。</p>
 */
@Component
public class CustomAgentModelReferenceProvider implements ModelReferenceProvider {

    private final CustomAgentRepository customAgentRepository;

    public CustomAgentModelReferenceProvider(CustomAgentRepository customAgentRepository) {
        this.customAgentRepository = customAgentRepository;
    }

    @Override
    public Kind kind() {
        return Kind.AGENT;
    }

    @Override
    public List<Reference> references(long tenantId, String modelId) {
        List<CustomAgentEntity> candidates = new ArrayList<>(customAgentRepository.listByTenant(tenantId));
        candidates.sort(Comparator
                .comparing(CustomAgentEntity::getName, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(CustomAgentEntity::getId, Comparator.nullsLast(Comparator.naturalOrder())));

        List<Reference> out = new ArrayList<>();
        for (CustomAgentEntity agent : candidates) {
            List<String> bindings = bindings(agent.getConfig(), modelId);
            if (!bindings.isEmpty()) {
                out.add(new Reference(String.valueOf(agent.getId()), agent.getName(), bindings));
            }
        }
        return out;
    }

    /** 绑定标签与顺序沿用旧 ModelService.agentBindings。 */
    private static List<String> bindings(String configRaw, String modelId) {
        List<String> bindings = new ArrayList<>();
        JsonNode config = parse(configRaw);
        if (config == null) {
            return bindings;
        }
        if (modelId.equals(text(config.get("modelId")))) {
            bindings.add("chat_model");
        }
        if (modelId.equals(text(config.get("rerankModelId")))) {
            bindings.add("rerank_model");
        }
        if (modelId.equals(text(config.get("vlmModelId")))) {
            bindings.add("vlm_model");
        }
        if (modelId.equals(text(config.get("asrModelId")))) {
            bindings.add("asr_model");
        }
        if (modelId.equals(text(config.get("queryUnderstandModelId")))) {
            bindings.add("query_understand_model");
        }
        JsonNode followUps = config.get("questionSuggestions");
        if (followUps != null && followUps.get("followUps") != null
                && modelId.equals(text(followUps.get("followUps").get("modelId")))) {
            bindings.add("follow_up_model");
        }
        return bindings;
    }

    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.lenient().readTree(raw);
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText(null);
    }
}
