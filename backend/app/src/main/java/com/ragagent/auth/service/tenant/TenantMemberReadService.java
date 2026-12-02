package com.ragagent.auth.service.tenant;

import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.assembler.TenantInvitationBoxVos;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.TenantMemberResponse;
import com.ragagent.auth.service.account.UserService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 成员控制面读模型：列表投影与直加/邀请共用的 201 响应。 */
@Service
public class TenantMemberReadService {

    private final TenantMemberService memberService;
    private final UserService userService;

    public TenantMemberReadService(TenantMemberService memberService, UserService userService) {
        this.memberService = memberService;
        this.userService = userService;
    }

    public TenantInvitationBoxVos.MemberListVo listMembers(long tenantId, String q, int page, int pageSize) {
        PageResult<TenantMember> rows =
                memberService.listMembersPage(tenantId, q, page, pageSize);
        List<String> ids = new ArrayList<>();
        for (TenantMember m : rows.items()) {
            ids.add(IdCodec.format(m.getUserId()));
        }
        Map<String, User> usersById = userService.getUsersByIds(ids);
        List<TenantMemberResponse> resp = new ArrayList<>(rows.items().size());
        for (TenantMember m : rows.items()) {
            resp.add(memberResponse(m, usersById.get(IdCodec.format(m.getUserId()))));
        }
        return new TenantInvitationBoxVos.MemberListVo(
                resp, page, pageSize, rows.total());
    }

    public PreparedResponse addByEmail(String email, long tenantId, TenantRole role,
            String invitedBy) {
        User user = userService.getUserByEmail(email);
        if (user == null) {
            throw BizException.of(TenantCode.USER_NOT_REGISTERED, 404);
        }
        return addMemberAndRespond(IdCodec.format(user.getId()), user.getEmail(), user.getUsername(),
                user.getAvatar(), tenantId, role, invitedBy);
    }

    public PreparedResponse addMemberAndRespond(String userId, String email, String username,
            String avatar, long tenantId, TenantRole role, String invitedBy) {
        try {
            TenantMember member = memberService.addMemberChecked(
                    userId, tenantId, role, invitedBy);
            return new PreparedResponse(new TenantMemberResponse(
                    IdCodec.format(member.getUserId()),
                    email == null ? "" : email,
                    username == null ? "" : username,
                    avatar == null ? "" : avatar,
                    member.getRole(),
                    member.getStatus(),
                    nullableId(member.getInvitedBy()),
                    member.getJoinedAt()), 201);
        } catch (TenantRbacException e) {
            switch (e.kind()) {
                case INVALID_TENANT_ROLE -> throw e.asValidationError();
                case API_KEY_CANNOT_ASSIGN_OWNER -> throw e.asForbidden();
                case MEMBERSHIP_ALREADY_EXISTS -> throw e.asConflict();
                default -> throw new BizException(AppError.of(TenantCode.MEMBER_ADD_FAILED, 500).withDetails(e.getMessage()));
            }
        }
    }

    private static TenantMemberResponse memberResponse(TenantMember member, User user) {
        return new TenantMemberResponse(
                IdCodec.format(member.getUserId()),
                user == null ? "" : user.getEmail(),
                user == null ? "" : user.getUsername(),
                user == null ? "" : user.getAvatar(),
                member.getRole(),
                member.getStatus(),
                nullableId(member.getInvitedBy()),
                member.getJoinedAt());
    }

    public record PreparedResponse(TenantMemberResponse body, int status) {
    }

    /** 邀请人可空：null 保持 null（契约要求），非空才格式化。 */
    private static String nullableId(Long id) {
        return id == null ? null : IdCodec.format(id);
    }
}
