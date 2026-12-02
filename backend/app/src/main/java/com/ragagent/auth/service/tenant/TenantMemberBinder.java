package com.ragagent.auth.service.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.web.JsonBodyErrors;
import com.ragagent.framework.web.RequestFields;
import java.util.ArrayList;
import java.util.List;

/**
 * 租户成员请求的兼容绑定器：保留旧解析器的 400 文案（EOF / Jackson 原文 / required 字段序）。
 *
 * <p>从 {@code TenantMemberController} 的静态段移出，控制器不再手工 readTree。</p>
 */
public final class TenantMemberBinder {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private TenantMemberBinder() {
    }

    /** 绑定 JSON body：空 → EMPTY_BODY；解析失败 → 400 + 解析器原文。 */
    public static JsonNode bindJson(String rawBody) {
        if (rawBody == null || rawBody.isEmpty()) {
            throw new BizException(AppError.of(TenantCode.MEMBER_BIND_INVALID, 400)
                    .withDetails(JsonBodyErrors.EMPTY_BODY));
        }
        try {
            return MAPPER.readTree(rawBody);
        } catch (Exception e) {
            throw new BizException(AppError.of(TenantCode.MEMBER_BIND_INVALID, 400)
                    .withDetails(e.getMessage()));
        }
    }

    /** required 校验：string 非空（纯空白通过）；多失败字段按声明序 \n 连接。 */
    public static void requireFields(JsonNode body, String... jsonFields) {
        List<String> lines = new ArrayList<>();
        for (String field : jsonFields) {
            JsonNode n = body.get(field);
            boolean missing = n == null || n.isNull() || (n.isTextual() && n.asText().isEmpty());
            if (missing) {
                String cap = Character.toUpperCase(field.charAt(0)) + field.substring(1);
                lines.add(RequestFields.message(cap, "required"));
            }
        }
        if (!lines.isEmpty()) {
            throw new BizException(AppError.of(TenantCode.MEMBER_BIND_INVALID, 400)
                    .withDetails(String.join("\n", lines)));
        }
    }
}
