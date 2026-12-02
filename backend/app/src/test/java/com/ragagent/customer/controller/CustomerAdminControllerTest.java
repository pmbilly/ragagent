package com.ragagent.customer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.customer.service.CustomerAdminService;
import org.junit.jupiter.api.Test;

/** 启停与档案更新必须走不同路径：只给 enabled 时不得触碰 display_name。 */
class CustomerAdminControllerTest {

    private static CustomerAdminService.CustomerRow row(boolean enabled) {
        return new CustomerAdminService.CustomerRow(
                "c1", "n", enabled ? "active" : "disabled", "***1234",
                0, 0, 0, null, null, null);
    }

    @Test
    void enabledOnlyDoesNotUpdateProfile() {
        CustomerAdminService service = mock(CustomerAdminService.class);
        when(service.setStatus(anyLong(), anyString(), eq(false))).thenReturn(row(false));
        CustomerAdminController controller = new CustomerAdminController(service);

        controller.update("c1", new CustomerAdminController.UpdateCustomerRequest(null, false));

        verify(service, never()).updateProfile(anyLong(), anyString(), any());
        verify(service).setStatus(0L, "c1", false);
    }

    @Test
    void profileOnlyDoesNotTouchStatus() {
        CustomerAdminService service = mock(CustomerAdminService.class);
        when(service.updateProfile(anyLong(), anyString(), eq("new"))).thenReturn(row(true));
        CustomerAdminController controller = new CustomerAdminController(service);

        controller.update("c1", new CustomerAdminController.UpdateCustomerRequest("new", null));

        verify(service).updateProfile(0L, "c1", "new");
        verify(service, never()).setStatus(anyLong(), anyString(), anyBoolean());
    }
}
