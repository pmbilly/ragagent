package com.ragagent.customer.controller;

import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户管理面（租户管理员）：列表 / 详情 / 启停 / 配额。
 *
 * <h2>边界</h2>
 * <p>只到账号维度——没有读取记忆或会话内容的端点。宿主能管客户账号，但读不到客户私人记忆，
 * 这条由 {@code check-customer-memory-isolation.py} 的 M1/M3 守着。</p>
 */
@RestController
@ApiResult
@Tag(name = "Customer Admin")
public class CustomerAdminController {

    private final CustomerAdminService service;

    public CustomerAdminController(CustomerAdminService service) {
        this.service = service;
    }

    /** 列表：{items,total,page,size}；{@code status} 可选（active/disabled）。 */
    @GetMapping("/api/admin/v1/customers")
    public ResponseEntity<CustomerAdminService.CustomerPage> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "20") int size) {
        return ResponseEntity.ok(service.list(currentTenant(), status, page, size));
    }

    /** 详情；不存在 404。 */
    @GetMapping("/api/admin/v1/customers/{id}")
    public ResponseEntity<CustomerAdminService.CustomerRow> detail(@PathVariable("id") String rawId) {
        long id = IdCodec.required(rawId, "id");
        try {
            return ResponseEntity.ok(service.detail(currentTenant(), id));
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 更新：body 允许 {@code displayName} / {@code enabled} 两键，未给的键不改。 */
    @PutMapping("/api/admin/v1/customers/{id}")
    public ResponseEntity<CustomerAdminService.CustomerRow> update(@PathVariable("id") String rawId,
                                                                  @RequestBody(required = false) UpdateCustomerRequest request) {
        long id = IdCodec.required(rawId, "id");
        UpdateCustomerRequest body = request == null ? new UpdateCustomerRequest(null, null) : request;
        long tenantId = currentTenant();
        try {
            CustomerAdminService.CustomerRow row;
            if (body.displayName() != null) {
                row = service.updateProfile(tenantId, id, body.displayName());
            } else {
                row = service.detail(tenantId, id);
            }
            if (body.enabled() != null) {
                row = service.setStatus(tenantId, id, body.enabled());
            }
            return ResponseEntity.ok(row);
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 删除结果：{memoriesErased, sessionsDeleted}。 */
    public record DeleteResult(long memoriesErased, int sessionsDeleted) {
    }

    /** 删除客户：**同步擦除记忆**，之后同一宿主用户再登录会新建 customer。 */
    @DeleteMapping("/api/admin/v1/customers/{id}")
    public ResponseEntity<DeleteResult> delete(@PathVariable("id") String rawId) {
        long id = IdCodec.required(rawId, "id");
        try {
            var outcome = service.delete(currentTenant(), id);
            return ResponseEntity.ok(new DeleteResult(outcome.memoriesErased(), outcome.sessionsDeleted()));
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 请求体：两键都可选；缺省 / 空体 → 两项皆 null（no-op）。 */
    public record UpdateCustomerRequest(String displayName, Boolean enabled) {
    }

    private static BizException notFound() {
        return BizException.of(CustomerCode.CUSTOMER_NOT_FOUND, 404);
    }

    private static long currentTenant() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0L : tid;
    }
}
