package com.ragagent.auth.service.tenant;

import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.assembler.TenantInvitationBoxVos;
import com.ragagent.auth.domain.TenantInvitation;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.InvitationLookupView;
import com.ragagent.auth.dto.tenant.TenantInvitationResponse;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.service.account.UserService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** 邀请控制面读模型：投影、用户/租户 hydrate、auto-accept 与成员响应。 */
@Service
public class TenantInvitationReadService {

    private static final String FRONTEND_BASE_URL_PROPERTY = "FRONTEND_BASE_URL";

    private final TenantInvitationService invitationService;
    private final UserService userService;
    private final TenantService tenantService;
    private final TenantMemberReadService memberReadService;
    private final Environment environment;

    public TenantInvitationReadService(TenantInvitationService invitationService,
            UserService userService, TenantService tenantService,
            TenantMemberReadService memberReadService, Environment environment) {
        this.invitationService = invitationService;
        this.userService = userService;
        this.tenantService = tenantService;
        this.memberReadService = memberReadService;
        this.environment = environment;
    }

    public TenantMemberReadService.PreparedResponse autoAcceptInvitationAndRespond(
            User user, long tenantId, TenantRole role, String invitedBy) {
        String userId = IdCodec.format(user.getId());
        TenantMemberReadService.PreparedResponse r = memberReadService.addMemberAndRespond(
                userId, user.getEmail(), user.getUsername(), user.getAvatar(),
                tenantId, role, invitedBy);
        invitationService.markPendingAcceptedIfExists(tenantId, userId);
        if (user.getTenantId() == null || user.getTenantId() == 0) {
            user.setTenantId(tenantId);
            try {
                userService.updateUser(user);
            } catch (RuntimeException e) {
                throw new BizException(AppError.of(TenantCode.INVITE_DEFAULT_WS_MEMBER, 500).withDetails(e.getMessage()));
            }
        }
        return r;
    }

    public void adoptHomeTenantIfTenantless(String caller, TenantMember member) {
        User user = userService.getUserById(caller);
        if (user != null && (user.getTenantId() == null || user.getTenantId() == 0)) {
            user.setTenantId(member.getTenantId());
            try {
                userService.updateUser(user);
            } catch (RuntimeException e) {
                throw new BizException(AppError.of(TenantCode.INVITE_DEFAULT_WS_ACCEPT, 500).withDetails(e.getMessage()));
            }
        }
    }

    public TenantInvitationResponse projectInvitation(TenantInvitation inv,
            Map<String, User> usersById, Map<Long, TenantRowView> tenantsById) {
        User invitee = usersById == null ? null : usersById.get(IdCodec.format(inv.getInviteeUserId()));
        User inviter = inv.getInvitedBy() == null || usersById == null
                ? null : usersById.get(IdCodec.format(inv.getInvitedBy()));
        TenantRowView tenant = tenantsById == null ? null : tenantsById.get(inv.getTenantId());
        return new TenantInvitationResponse(
                String.valueOf(inv.getId()), inv.getTenantId(), tenant == null ? "" : tenant.getName(),
                IdCodec.format(inv.getInviteeUserId()), invitee == null ? "" : invitee.getEmail(),
                invitee == null ? "" : invitee.getUsername(), nullableId(inv.getInvitedBy()),
                inviter == null ? "" : inviter.getEmail(),
                inviter == null ? "" : inviter.getUsername(),
                inv.getRole(), inv.getStatus(), inv.getMessage(), inv.getExpiresAt(),
                inv.getRespondedAt(), inv.getCreatedAt(), "",
                inv.getInviteeUserId() == null,
                inv.getAcceptedCount());
    }

    public InvitationLookupView lookupView(String token) {
        try {
            TenantInvitation inv = invitationService.lookupByToken(token);
            return new InvitationLookupView(
                    inv.getTenantId(), inv.getRole(), inv.getExpiresAt());
        } catch (TenantRbacException e) {
            throw new BizException(AppError.of(TenantCode.INVITE_LINK_GONE, 410));
        }
    }

    public TenantInvitationResponse createInvitationResponse(long tenantId, User user,
            TenantRole role, String invitedBy, String message) {
        TenantInvitation inv = invitationService.create(
                tenantId, IdCodec.format(user.getId()), role, invitedBy, message);
        Map<String, User> usersById = new HashMap<>();
        usersById.put(IdCodec.format(user.getId()), user);
        if (invitedBy != null) {
            User inviter = userService.getUserById(invitedBy);
            if (inviter != null) {
                usersById.put(IdCodec.format(inviter.getId()), inviter);
            }
        }
        return projectInvitation(inv, usersById, null);
    }

    public TenantInvitationResponse createShareLinkResponse(long tenantId, TenantRole role,
            String invitedBy, String message) {
        TenantInvitation inv;
        try {
            inv = invitationService.createShareLink(tenantId, role, invitedBy, message);
        } catch (TenantRbacException e) {
            if (e.kind() == TenantRbacException.Kind.API_KEY_CANNOT_ASSIGN_OWNER) {
                throw e.asForbidden();
            }
            throw new BizException(AppError.of(TenantCode.SHARE_LINK_FAILED, 500).withDetails(e.getMessage()));
        }
        return projectInvitationWithLink(inv, hydrateUsers(List.of(inv)), null);
    }

    public TenantInvitationResponse projectInvitationWithLink(TenantInvitation inv,
            Map<String, User> usersById, Map<Long, TenantRowView> tenantsById) {
        TenantInvitationResponse base = projectInvitation(inv, usersById, tenantsById);
        String inviteUrl = "";
        if (TenantInvitationService.STATUS_PENDING.equals(inv.getStatus())
                && inv.getToken() != null && !inv.getToken().isEmpty()) {
            inviteUrl = frontendBaseUrl() + "/register?token=" + inv.getToken();
        }
        return new TenantInvitationResponse(base.id(), base.tenantId(), base.tenantName(),
                base.inviteeUserId(), base.inviteeEmail(), base.inviteeName(), base.invitedBy(),
                base.inviterEmail(), base.inviterName(), base.role(), base.status(), base.message(),
                base.expiresAt(), base.respondedAt(), base.createdAt(), inviteUrl,
                base.isShareLink(), base.acceptedCount());
    }

    public String frontendBaseUrl() {
        String candidate = environment.getProperty(FRONTEND_BASE_URL_PROPERTY, "");
        String out = candidate == null ? "" : candidate.trim();
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    public Map<String, User> hydrateUsers(List<TenantInvitation> invs) {
        Map<String, User> out = new HashMap<>();
        if (invs == null || invs.isEmpty()) {
            return out;
        }
        Set<String> ids = new java.util.HashSet<>();
        for (TenantInvitation inv : invs) {
            if (inv.getInviteeUserId() != null) {
                ids.add(IdCodec.format(inv.getInviteeUserId()));
            }
            if (inv.getInvitedBy() != null) {
                ids.add(IdCodec.format(inv.getInvitedBy()));
            }
        }
        try {
            return userService.getUsersByIds(ids);
        } catch (RuntimeException e) {
            return out;
        }
    }

    public Map<Long, TenantRowView> hydrateTenants(List<TenantInvitation> invs) {
        Map<Long, TenantRowView> out = new HashMap<>();
        if (invs == null || invs.isEmpty()) {
            return out;
        }
        Set<Long> ids = new java.util.HashSet<>();
        for (TenantInvitation inv : invs) {
            ids.add(inv.getTenantId());
        }
        try {
            return tenantService.getTenantsByIds(ids);
        } catch (RuntimeException e) {
            return out;
        }
    }

    public static TenantInvitationBoxVos.InvitationMembershipVo membershipResponse(
            TenantMember member, String tenantName) {
        return TenantInvitationBoxVos.InvitationMembershipVo.of(
                member.getJoinedAt(), member.getRole(), member.getStatus(),
                member.getTenantId(), tenantName);
    }

    private static String nullableId(Long id) {
        return id == null ? null : IdCodec.format(id);
    }

}
