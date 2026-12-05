package com.ragagent.auth.assembler;

import com.ragagent.auth.controller.vo.APIPrincipalConfigRespVo;
import com.ragagent.auth.controller.vo.APIPrincipalTestTokenRespVo;
import com.ragagent.auth.controller.vo.AuthConfigRespVo;
import com.ragagent.auth.controller.vo.AuthLoginRespVo;
import com.ragagent.auth.controller.vo.CurrentUserRespVo;
import com.ragagent.auth.controller.vo.InvitationLookupRespVo;
import com.ragagent.auth.controller.vo.MembershipVo;
import com.ragagent.auth.controller.vo.OidcAuthUrlRespVo;
import com.ragagent.auth.controller.vo.OidcConfigRespVo;
import com.ragagent.auth.controller.vo.TenantInvitationRespVo;
import com.ragagent.auth.controller.vo.TenantMemberRespVo;
import com.ragagent.auth.controller.vo.TenantRespVo;
import com.ragagent.auth.controller.vo.TokenPairRespVo;
import com.ragagent.auth.controller.vo.UserCapabilitiesVo;
import com.ragagent.auth.controller.vo.UserInfoVo;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.account.AuthConfigResponse;
import com.ragagent.auth.dto.account.AuthLoginResponse;
import com.ragagent.auth.dto.account.CurrentUserResponse;
import com.ragagent.auth.dto.account.OidcAuthUrlResponse;
import com.ragagent.auth.dto.account.OidcConfigResponse;
import com.ragagent.auth.dto.account.TokenPairResponse;
import com.ragagent.auth.dto.account.UserCapabilities;
import com.ragagent.auth.dto.account.UserInfo;
import com.ragagent.auth.dto.tenant.APIPrincipalDtos;
import com.ragagent.auth.dto.tenant.InvitationLookupResponse;
import com.ragagent.auth.dto.tenant.Membership;
import com.ragagent.auth.dto.tenant.TenantInvitationResponse;
import com.ragagent.auth.dto.tenant.TenantMemberResponse;
import com.ragagent.auth.dto.tenant.TenantResponse;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantRole;
import java.util.List;
import org.mapstruct.IterableMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.factory.Mappers;

/** 认证域响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface AuthAssembler {

    AuthAssembler INSTANCE = Mappers.getMapper(AuthAssembler.class);

    /**
     * 登录响应组装规则：active tenant 按 membership 角色决定秘密字段是否输出。
     * 接受 Object 入口，控制器不 import 实体。
     */
    static AuthLoginResponse toAuthLoginResponse(Object user, TenantRowView activeTenant,
            List<Membership> memberships, String token, String refreshToken) {
        TenantResponse tenantResp = null;
        if (activeTenant != null) {
            String role = membershipRoleForTenant(memberships, activeTenant.getId());
            tenantResp = TenantResponse.from(activeTenant,
                    TenantRole.fromString(role).hasPermission(TenantRole.ADMIN));
        }
        return new AuthLoginResponse((User) user, tenantResp, memberships, token, refreshToken);
    }

    /**
     * 取用户在指定空间的成员角色；无成员或角色无效返回空串。
     *
     * <p>登录响应与 switch-tenant 响应共用同一「active tenant 秘密字段裁剪」口径。</p>
     */
    static String membershipRoleForTenant(List<Membership> memberships, long tenantId) {
        if (memberships == null) {
            return "";
        }
        for (Membership m : memberships) {
            if (m != null && m.tenantId() == tenantId && TenantRole.fromString(m.role()).isValid()) {
                return m.role();
            }
        }
        return "";
    }

    /** 装配认证配置。 */
    AuthConfigRespVo toAuthConfigVo(AuthConfigResponse src);

    /** 装配登录响应；用户字段按实体投影原样透传。 */
    AuthLoginRespVo toLoginVo(AuthLoginResponse src);

    /** 装配当前用户视图。 */
    CurrentUserRespVo toCurrentUserVo(CurrentUserResponse src);

    /** 装配用户信息；{@code tenantId} 经 IdCodec 转字符串。 */
    @Mapping(target = "tenantId", qualifiedByName = "longIdToString")
    UserInfoVo toUserInfoVo(UserInfo src);

    /** 装配租户投影；秘密字段的可见性已由源 DTO 决定。 */
    TenantRespVo toTenantVo(TenantResponse src);

    /** 装配令牌对。 */
    TokenPairRespVo toTokenPairVo(TokenPairResponse src);

    /** 装配邀请查询结果。 */
    InvitationLookupRespVo toInvitationLookupVo(InvitationLookupResponse src);

    /** 装配 OIDC 配置。 */
    OidcConfigRespVo toOidcConfigVo(OidcConfigResponse src);

    /** 装配 OIDC 授权地址。 */
    OidcAuthUrlRespVo toOidcAuthUrlVo(OidcAuthUrlResponse src);

    /** 装配成员投影。 */
    TenantMemberRespVo toMemberVo(TenantMemberResponse src);

    /** 装配邀请投影。 */
    TenantInvitationRespVo toInvitationVo(TenantInvitationResponse src);

    /** 装配 API 主体配置。 */
    APIPrincipalConfigRespVo toApiPrincipalConfigVo(APIPrincipalDtos.APIPrincipalConfigResponse src);

    /** 装配 API 主体测试令牌。 */
    APIPrincipalTestTokenRespVo toApiPrincipalTestTokenVo(
            APIPrincipalDtos.APIPrincipalTestTokenResponse src);

    /** 装配能力视图。 */
    UserCapabilitiesVo toCapabilitiesVo(UserCapabilities src);

    /** 装配成员视图；{@code tenantId} 经 IdCodec 转字符串。 */
    @Mapping(target = "tenantId", qualifiedByName = "boxedIdToString")
    MembershipVo toMembershipVo(Membership src);

    /** 装配成员视图列表；null → null。 */
    @IterableMapping(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_NULL)
    List<MembershipVo> toMembershipVoList(List<Membership> src);

    /** long id → 十进制字符串。 */
    @Named("longIdToString")
    default String longIdToString(long id) {
        return IdCodec.format(id);
    }

    /** Long id → 十进制字符串（null → 空串）。 */
    @Named("boxedIdToString")
    default String boxedIdToString(Long id) {
        return IdCodec.format(id);
    }
}
