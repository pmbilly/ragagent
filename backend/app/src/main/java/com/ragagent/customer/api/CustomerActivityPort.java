package com.ragagent.customer.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 客户活跃度端口：管理面列表展示「会话数 / 消息数 / 最后活跃」（只给统计，不给内容）。
 *
 * <p>实现落在会话域（{@code session.adapter}）——客户域读不到会话与消息表，
 * 跨域只经本契约。</p>
 */
public interface CustomerActivityPort {

    /**
     * 单个客户的活跃度。
     *
     * @param sessionCount 会话数
     * @param messageCount 消息数（用户 + 助手，不含软删）
     * @param lastActiveAt 最后一条消息时间；没有任何消息时为 {@code null}
     */
    record Activity(int sessionCount, long messageCount, OffsetDateTime lastActiveAt) {

        /** 空活跃度（没有会话的客户）。 */
        public static Activity empty() {
            return new Activity(0, 0L, null);
        }
    }

    /**
     * 批量取活跃度。
     *
     * @param tenantId    租户
     * @param customerIds 客户 id 列表（一页 ≤ 100）
     * @return customerId → 活跃度；没有会话的客户不出现在 map 里（调用方按 {@link Activity#empty()} 处理）
     */
    Map<String, Activity> activities(long tenantId, List<String> customerIds);
}
