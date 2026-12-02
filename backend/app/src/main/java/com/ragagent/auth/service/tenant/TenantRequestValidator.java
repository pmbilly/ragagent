package com.ragagent.auth.service.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.framework.web.JsonBodyErrors;
import com.ragagent.framework.web.RequestFields;

/**
 * 租户目录的绑定错误形态助手（全静态）：
 * 请求绑定 mapper（EOF/语法/类型错误 → 文案）、
 * validator 错误文案、Unicode trim。四簇协作者共用。
 */
final class TenantRequestValidator {

    /** 请求绑定 mapper：忽略未知字段（FAIL_ON_UNKNOWN off）；
     *  JavaTimeModule 供含 created_at 等时间字段的全路径往返 */
    static final ObjectMapper MAPPER = JsonMappers.lenient();
    /** string 字段类型检查；违规返回字段级类型文案，否则 null。 */
    static String stringFieldTypeError(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull() || node.isTextual()) {
            return null;
        }
        return RequestFields.wrongType(field, "string", ToolJson.nodeTypeLabel(node));
    }
    // ── 绑定与错误形态（对照 AuthController 的既有模式） ─────────────────────

    /** 已由 MVC 解析的 JSON 树 → 强类型（空节点语义与 {@link #bindBody} 一致）。 */
    static <T> T bindNode(JsonNode node, Class<T> type, DomainCode code) {
        if (node == null || node.isMissingNode()) {
            throw invalidParams(code, JsonBodyErrors.EMPTY_BODY);
        }
        if (node.isNull()) {
            return null;
        }
        try {
            return MAPPER.treeToValue(node, type);
        } catch (Exception e) {
            throw invalidParams(code, e.getMessage());
        }
    }

    static String bindingError(String field, String tag) {
        return RequestFields.message(field, tag);
    }

    /** 校验失败：400 + details 原文。 */
    static BizException invalidParams(DomainCode code, String details) {
        return new BizException(AppError.of(code, 400).withDetails(details));
    }

    /** 去除首尾 Unicode 空白（{@link String#strip}，null 归空串）。 */
    static String stripToEmpty(String s) {
        return s == null ? "" : s.strip();
    }
}
