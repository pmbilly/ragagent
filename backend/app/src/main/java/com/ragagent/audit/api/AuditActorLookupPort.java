package com.ragagent.audit.api;

import java.util.Collection;
import java.util.Map;

/**
 * 审计 actor 展示名端口：audit 声明、auth 实现。
 *
 * <p>方向约束：auth 已经依赖 {@code audit.api}（写审计行），audit 不能再反向 import
 * auth，否则形成 {@code audit ⇄ auth} 包级环。展示名属于“audit 需要 auth 的数据”，
 * 按 D25 由下级声明端口、上级实现。</p>
 */
public interface AuditActorLookupPort {

    /** 按 actor_user_id 批量取展示名（username → email 回退）；缺失 id 不出现。 */
    Map<String, String> displayNames(Collection<String> userIds);
}
