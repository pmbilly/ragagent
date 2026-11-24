package com.ragagent.customer.api;

import java.util.List;
import java.util.Map;

/**
 * 客户记忆统计端口：管理面列表展示「记忆条数」（只给计数，不给内容）。
 *
 * <p>实现落在记忆域（{@code memory.adapter}）——客户域读不到记忆表，跨域只经本契约；
 * 隔离守卫 M1 因此保持「客户域不得 import 记忆域」不破。</p>
 */
public interface CustomerMemoryStatsPort {

    /**
     * 批量取记忆条数。
     *
     * @param tenantId    租户
     * @param customerIds 客户 id 列表（通常一页 ≤ 100）
     * @return customerId → 记忆条数；没有记忆主体的客户不出现在 map 里（调用方按 0 处理）
     */
    Map<String, Integer> itemCounts(long tenantId, List<String> customerIds);
}
