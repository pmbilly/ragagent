package com.ragagent.audit.assembler;

import com.ragagent.audit.controller.vo.AuditLogItemVo;
import com.ragagent.audit.controller.vo.AuditLogListRespVo;
import com.ragagent.audit.domain.AuditLog;
import com.ragagent.audit.dto.AuditLogListResponse;
import com.ragagent.framework.persistence.IdCodec;
import java.util.List;
import java.util.Map;

/** 审计域对象到 HTTP 响应 VO 的装配。 */
public final class AuditLogAssembler {

    private AuditLogAssembler() {
    }

    /** 装配审计列表；{@code nextCursor} 由源 DTO 计算，此处原样透传。 */
    public static AuditLogListRespVo toVo(AuditLogListResponse src) {
        return toVo(src, Map.of());
    }

    /** 装配审计列表，并按 actor_user_id 注入展示名（目录缺失的 id 省略该键）。 */
    public static AuditLogListRespVo toVo(AuditLogListResponse src, Map<String, String> actorDisplayNames) {
        if (src == null) {
            return null;
        }
        List<AuditLog> items = src.items();
        List<AuditLogItemVo> voItems = items == null
                ? null
                : items.stream().map(item -> toItemVo(item, actorDisplayNames)).toList();
        return new AuditLogListRespVo(voItems, src.nextCursor());
    }

    /** 装配单行审计记录。 */
    public static AuditLogItemVo toItemVo(AuditLog src) {
        return toItemVo(src, Map.of());
    }

    /** 装配单行审计记录，{@code actorDisplayName} 有值才随行输出。 */
    public static AuditLogItemVo toItemVo(AuditLog src, Map<String, String> actorDisplayNames) {
        if (src == null) {
            return null;
        }
        String actorId = IdCodec.format(src.getActorUserId());
        return new AuditLogItemVo(
                src.getId() == null ? null : String.valueOf(src.getId()),
                src.getTenantId(),
                IdCodec.format(src.getActorUserId()),
                src.getActorRole(),
                src.getAction(),
                src.getScopeType(),
                src.getScopeId(),
                src.getTargetType(),
                src.getTargetId(),
                IdCodec.format(src.getTargetUserId()),
                src.getRequestPath(),
                src.getRequestMethod(),
                src.getOutcome(),
                src.getDetails(),
                src.getCreatedAt(),
                actorDisplayNames.getOrDefault(actorId, ""));
    }
}
