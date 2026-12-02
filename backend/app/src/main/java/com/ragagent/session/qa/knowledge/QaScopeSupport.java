package com.ragagent.session.qa.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.qa.QaRequestAssembler;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * QA 解析簇共用的纯集合/scope 辅助（自 {@code SessionKnowledgeQaService} 外提）。
 *
 * <p>解析协作者（{@code QaModelSelection}/{@code QaKbScope}/
 * {@code QaMentionTagScope}/{@code QaSearchTargets}）只依赖端口与协作者，
 * 不经宿主静态回引取这些 helpers；调用方直接引用本类。</p>
 */
final class QaScopeSupport {

    private QaScopeSupport() {
    }

    /** 当前语言（dev 缺省 en-US）。 */
    static String currentLanguage() {
        return "en-US";
    }

    /**
     * 判定骨架：作用域租户为 0 / 属主租户为 0 ⇒ 否；同租户 ⇒ 是；否则交给共享判定。
     * 抽成静态纯函数以便脱离 Spring 上下文做回归（API-key 作用域与共享判定在调用方装配）。
     */
    static boolean kbReadableByCaller(Long scopeTenantId, long ownerTenantId,
                                      BooleanSupplier sharedPermitsViewer) {
        if (scopeTenantId == null || scopeTenantId == 0 || ownerTenantId == 0) {
            return false;
        }
        if (scopeTenantId == ownerTenantId) {
            return true;
        }
        return sharedPermitsViewer != null && sharedPermitsViewer.getAsBoolean();
    }

    /** 文本数组字段解析（非数组/非文本项忽略）。 */
    static List<String> stringListOf(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                if (n.isTextual()) {
                    out.add(n.asText());
                }
            }
        }
        return out;
    }

    static long requireTenantId() {
        Long tid = TenantContext.currentTenantId();
        if (tid == null) {
            throw new IllegalStateException("tenant ID not found in context");
        }
        return tid;
    }

    /** tag 范围按 KB 分组合并（去空 KB/空/重复 tag）。 */
    static Map<String, List<String>> mergeTagScopesByKb(List<QaRequestAssembler.TagScope> scopes) {
        Map<String, List<String>> byKb = new LinkedHashMap<>();
        Map<String, Set<String>> seen = new LinkedHashMap<>();
        if (scopes == null) {
            return byKb;
        }
        for (QaRequestAssembler.TagScope scope : scopes) {
            if (scope.knowledgeBaseId.isEmpty()) {
                continue;
            }
            Set<String> seenTags = seen.computeIfAbsent(scope.knowledgeBaseId, k -> new LinkedHashSet<>());
            for (String tagId : scope.tagIds) {
                if (tagId.isEmpty() || seenTags.contains(tagId)) {
                    continue;
                }
                seenTags.add(tagId);
                byKb.computeIfAbsent(scope.knowledgeBaseId, k -> new ArrayList<>()).add(tagId);
            }
        }
        return byKb;
    }

    /** 是否有知识检索范围（以 target 视图判；原门面实现整体搬迁）。 */
    static boolean hasKnowledgeRetrievalScope(List<SessionKnowledgeQaService.SearchTargetView> targets,
            List<String> kbIds, List<String> knowledgeIds) {
        if (!kbIds.isEmpty() || !knowledgeIds.isEmpty()) {
            return true;
        }
        for (SessionKnowledgeQaService.SearchTargetView t : targets) {
            if (!t.tagIds.isEmpty() || !t.knowledgeIds.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 按 Unicode 码点截断（原门面实现整体搬迁；门面保留同签名纯委托）。 */
    static String substringByCodePoints(String s, int max) {
        int i = 0;
        int cp = 0;
        while (i < s.length() && cp < max) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            cp++;
        }
        return s.substring(0, i);
    }

    static List<String> uniqueNonEmptyStrings(List<String> values) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        if (values == null) {
            return out;
        }
        for (String value : values) {
            if (value == null || value.isEmpty() || seen.contains(value)) {
                continue;
            }
            seen.add(value);
            out.add(value);
        }
        return out;
    }

    static List<String> intersectStrings(List<String> left, List<String> right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) {
            return new ArrayList<>();
        }
        Set<String> rightSet = new LinkedHashSet<>(right);
        List<String> out = new ArrayList<>();
        for (String value : left) {
            if (rightSet.contains(value)) {
                out.add(value);
            }
        }
        return out;
    }
}
