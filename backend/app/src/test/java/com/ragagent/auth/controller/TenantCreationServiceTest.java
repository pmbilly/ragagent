package com.ragagent.auth.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.apikey.service.ApiKeyAdminAdapter;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.CreateTenantRequest;
import com.ragagent.auth.dto.TenantCreateRespVo;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.service.TenantMemberService;
import com.ragagent.auth.service.TenantService;
import com.ragagent.auth.service.UserService;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.BizException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 创建租户的配额预检与回滚分支（不启动 Spring 上下文）。 */
class TenantCreationServiceTest {

    private static final String USER_ID = "u-1";
    private static final long TENANT_ID = 10002L;
    private static final long CREATED_ID = 7L;

    private final TenantService tenantService = mock(TenantService.class);
    private final TenantMemberService memberService = mock(TenantMemberService.class);
    private final UserService userService = mock(UserService.class);
    private final SystemSettingGateway settings = mock(SystemSettingGateway.class);
    private final ApiKeyAdminAdapter apiKeyAdmin = mock(ApiKeyAdminAdapter.class);

    private TenantCreationService service;

    @BeforeEach
    void setUp() {
        service = new TenantCreationService(tenantService, memberService, userService,
                settings, apiKeyAdmin, new TenantProperties(null, true, 0));
        User caller = new User();
        caller.setId(USER_ID);
        caller.setTenantId(TENANT_ID);
        when(userService.getCurrentUser()).thenReturn(caller);
        when(settings.getBool(eq("tenant.self_service_creation_enabled"), anyString(), anyBoolean()))
                .thenReturn(true);
        when(settings.getInt(eq("tenant.max_owned_per_user"), anyString(), anyLong())).thenReturn(10L);
        when(memberService.listByUser(USER_ID)).thenReturn(List.of());
        TenantRowView created = new TenantRowView();
        created.setId(CREATED_ID);
        created.setName("ct-created");
        created.setStatus("active");
        when(tenantService.createTenant(any())).thenReturn(created);
    }

    @Test
    void ownerFailureRollsBackTenant() {
        when(memberService.ensureOwner(USER_ID, CREATED_ID)).thenThrow(new RuntimeException("boom"));

        BizException error = assertThrows(BizException.class, () -> service.createTenant(request("ct-a")));

        assertEquals(TenantCode.CREATE_OWNERSHIP_FAILED.code(), error.appError().code());
        verify(tenantService).deleteTenant(CREATED_ID);
    }

    @Test
    void quotaReachedRejectsBeforeCreate() {
        when(settings.getInt(eq("tenant.max_owned_per_user"), anyString(), anyLong())).thenReturn(1L);
        List<TenantMember> owned = new ArrayList<>();
        TenantMember member = new TenantMember();
        member.setUserId(USER_ID);
        member.setRole("owner");
        owned.add(member);
        when(memberService.listByUser(USER_ID)).thenReturn(owned);

        BizException error = assertThrows(BizException.class, () -> service.createTenant(request("ct-b")));

        assertEquals(TenantCode.QUOTA_EXCEEDED.code(), error.appError().code());
        verify(tenantService, never()).createTenant(any());
    }

    @Test
    void autoKeyFailureDoesNotBreakCreation() {
        when(settings.getBool(eq("tenant.auto_create_api_key"), anyString(), anyBoolean())).thenReturn(true);
        when(apiKeyAdmin.createDefaultTenantKey(CREATED_ID)).thenThrow(new RuntimeException("no key"));

        TenantCreateRespVo result = service.createTenant(request("ct-c"));

        assertEquals(CREATED_ID, result.id());
        assertNull(result.apiKey());
        verify(memberService).ensureOwner(USER_ID, CREATED_ID);
    }

    private static CreateTenantRequest request(String name) {
        return new CreateTenantRequest(name, null, null, null, null, null, null, null,
                null, null, null, null, null);
    }
}
