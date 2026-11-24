package com.ragagent.customer.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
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

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final CustomerAdminService service;

    public CustomerAdminController(CustomerAdminService service) {
        this.service = service;
    }

    /** 列表：{items,total,page,size}；{@code status} 可选（active/disabled）。 */
    @GetMapping("/api/v1/customers")
    public ResponseEntity<CustomerAdminService.CustomerPage> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "20") int size) {
        return ResponseEntity.ok(service.list(currentTenant(), status, page, size));
    }

    /** 详情；不存在 404。 */
    @GetMapping("/api/v1/customers/{id}")
    public ResponseEntity<CustomerAdminService.CustomerRow> detail(@PathVariable String id) {
        try {
            return ResponseEntity.ok(service.detail(currentTenant(), id));
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 更新：body 允许 {@code displayName} / {@code quota} / {@code enabled} 三键，未给的键不改。 */
    @PutMapping("/api/v1/customers/{id}")
    public ResponseEntity<CustomerAdminService.CustomerRow> update(@PathVariable String id,
                                                                  @RequestBody(required = false) String rawBody) {
        UpdateBody body = bind(rawBody);
        long tenantId = currentTenant();
        try {
            CustomerAdminService.CustomerRow row = service.updateProfile(tenantId, id, body.displayName, body.quota);
            if (body.enabled != null) {
                row = service.setStatus(tenantId, id, body.enabled);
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
    @DeleteMapping("/api/v1/customers/{id}")
    public ResponseEntity<DeleteResult> delete(@PathVariable String id) {
        try {
            var outcome = service.delete(currentTenant(), id);
            return ResponseEntity.ok(new DeleteResult(outcome.memoriesErased(), outcome.sessionsDeleted()));
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 请求体：三键都可选。 */
    private record UpdateBody(String displayName, String quota, Boolean enabled) {
    }

    private UpdateBody bind(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return new UpdateBody(null, null, null);
        }
        try {
            return MAPPER.readValue(rawBody, UpdateBody.class);
        } catch (Exception e) {
            throw new BizException(AppError.badRequest("invalid request body"));
        }
    }

    private static BizException notFound() {
        return new BizException(AppError.notFound("customer not found"));
    }

    private static long currentTenant() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0L : tid;
    }
}
