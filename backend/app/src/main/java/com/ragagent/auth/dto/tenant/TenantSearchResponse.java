package com.ragagent.auth.dto.tenant;

import com.ragagent.framework.pagination.PageResult;
import java.util.List;

/**
 * {@code GET /api/v1/tenants/search} 的裸分页载荷（{items,total,page,pageSize}，
 * 无 success/data 信封之外的第二层包装）。条目为租户行视图，键序与既有一致。
 */
public record TenantSearchResponse(List<TenantRowView> items, long total, int page, int pageSize) {
    public TenantSearchResponse {
        items = items == null ? List.of() : items;
    }

    public static TenantSearchResponse from(PageResult<TenantRowView> result, int page, int pageSize) {
        return new TenantSearchResponse(result.items(), result.total(), page, pageSize);
    }
}
