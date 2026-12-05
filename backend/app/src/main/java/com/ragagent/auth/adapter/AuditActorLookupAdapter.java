package com.ragagent.auth.adapter;

import com.ragagent.audit.api.AuditActorLookupPort;
import com.ragagent.auth.api.AuthUserView;
import com.ragagent.auth.api.UserLookupPort;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link AuditActorLookupPort} 的唯一实现：委托 {@link UserLookupPort} 批量取用户，
 * 只投影展示名（username → email 回退）。
 */
@Component
public class AuditActorLookupAdapter implements AuditActorLookupPort {

    private final UserLookupPort userLookupPort;

    public AuditActorLookupAdapter(UserLookupPort userLookupPort) {
        this.userLookupPort = userLookupPort;
    }

    @Override
    public Map<String, String> displayNames(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Map<String, AuthUserView> users = userLookupPort.byIds(userIds);
        Map<String, String> out = new LinkedHashMap<>(users.size());
        users.forEach((id, user) -> {
            String name = user == null || user.username() == null ? "" : user.username().trim();
            if (name.isEmpty() && user != null && user.email() != null) {
                name = user.email().trim();
            }
            if (!name.isEmpty()) {
                out.put(id, name);
            }
        });
        return out;
    }
}
