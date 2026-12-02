package com.ragagent.auth.dto.tenant;

import java.util.List;

/**
 * {@code GET /api/v1/tenants} 的列表载荷（调用者活动空间的单元素形态）。
 */
public record TenantListResponse(List<TenantResponse> items) {
    public TenantListResponse {
        items = items == null ? List.of() : items;
    }
}
