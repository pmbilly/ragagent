package com.ragagent.auth.assembler;

import com.ragagent.auth.dto.tenant.TenantInvitationResponse;
import com.ragagent.auth.dto.tenant.TenantMemberResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 邀请收件箱/成员列表的响应 VO（WP3e 类型化：固定字段 Map 全部 VO 化）。
 *
 * <p>字段声明序 = 既有 Map 插入序 = golden 的 JSON 键序；joinedAt 的
 * OffsetDateTime 序列化形态不变。</p>
 */
public final class TenantInvitationBoxVos {

    /** membershipResponse 的 body 形态（accept/accept-by-token 两端点共用）。 */
    public record InvitationMembershipVo(MembershipVo membership, String tenantName) {

        /** membership 子对象（键序 joinedAt、role、status、tenantId）。 */
        public record MembershipVo(OffsetDateTime joinedAt, String role, String status,
                                   @Schema(type = "string") Long tenantId) {
        }

        public static InvitationMembershipVo of(OffsetDateTime joinedAt, String role,
                String status, @Schema(type = "string") Long tenantId, String tenantName) {
            return new InvitationMembershipVo(
                    new MembershipVo(joinedAt, role, status, tenantId),
                    tenantName == null ? "" : tenantName);
        }
    }

    /** GET /me/invitations 列表形态（键序 invitations、total）。 */
    public record MyInvitationsVo(List<TenantInvitationResponse> invitations, int total) {
    }

    /** GET /me/invitations/pending-count 形态。 */
    public record PendingCountVo(long pendingCount) {
    }

    /** 成员分页列表形态（键序 members、page、pageSize、total）。 */
    public record MemberListVo(List<TenantMemberResponse> members, int page, int pageSize,
                               long total) {
    }

    private TenantInvitationBoxVos() {
    }
}
