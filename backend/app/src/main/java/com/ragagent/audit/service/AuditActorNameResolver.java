package com.ragagent.audit.service;

import com.ragagent.audit.api.AuditActorLookupPort;
import com.ragagent.audit.dto.AuditLogListResponse;
import com.ragagent.framework.persistence.IdCodec;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 审计 actor 展示名解析：一页一次批量 IN，不做 N+1。
 *
 * <p>展示名是响应增强：目录读失败只降级为空表，绝不让审计列表 500。</p>
 */
@Service
public class AuditActorNameResolver {

    private static final Logger log = LoggerFactory.getLogger(AuditActorNameResolver.class);

    private final AuditActorLookupPort actorLookup;

    public AuditActorNameResolver(AuditActorLookupPort actorLookup) {
        this.actorLookup = actorLookup;
    }

    /** 解析本页所有 actor_user_id 的展示名；无 actor 行返回空表。 */
    public Map<String, String> resolve(AuditLogListResponse response) {
        if (response == null || response.items() == null || response.items().isEmpty()) {
            return Map.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (var item : response.items()) {
            if (item != null && item.getActorUserId() != null) {
                ids.add(IdCodec.format(item.getActorUserId()));
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return actorLookup.displayNames(ids);
        } catch (RuntimeException e) {
            log.warn("Failed to resolve audit actor display names", e);
            return Map.of();
        }
    }
}
