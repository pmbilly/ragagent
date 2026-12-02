package com.ragagent.auth.dto.tenant;

import java.util.List;

/** 租户邀请列表：{invitations,page,pageSize,total}。 */
public record TenantInvitationListResponse(
        List<TenantInvitationResponse> invitations, int page, int pageSize, long total) {
}
