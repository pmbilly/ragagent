package com.ragagent.customer.controller;

import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.api.ImBindingPort;
import com.ragagent.customer.controller.vo.ImBindingCodeVo;
import com.ragagent.customer.controller.vo.ImBindingUnbindVo;
import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * IM 绑定管理面（租户管理员）：签发绑定码、解绑。
 *
 * <p>绑定码明文只在本响应回显一次；IM 内用户发送 {@code 绑定 <code>}（或 {@code bind <code>}）完成绑定。</p>
 */
@RestController
@ApiResult
@Tag(name = "Customer IM Binding")
public class CustomerImBindingController {

    private final ImBindingPort bindingPort;

    public CustomerImBindingController(ImBindingPort bindingPort) {
        this.bindingPort = bindingPort;
    }

    /** 签发 6 位绑定码（10 分钟有效；签发新码作废旧码）。 */
    @PostMapping("/api/admin/v1/customers/{id}/im-bindings/code")
    public ResponseEntity<ImBindingCodeVo> issueCode(@PathVariable("id") String rawId) {
        long id = IdCodec.required(rawId, "id");
        try {
            ImBindingPort.IssuedCode issued = bindingPort.issueCode(currentTenant(), id);
            return ResponseEntity.ok(new ImBindingCodeVo(issued.code(), issued.expiresAt()));
        } catch (CustomerAdminService.CustomerNotFoundException e) {
            throw notFound();
        }
    }

    /** 解绑（软删；绑定不存在也回 200）。 */
    @DeleteMapping("/api/admin/v1/customers/{id}/im-bindings/{platform}/{openid}")
    public ResponseEntity<ImBindingUnbindVo> unbind(@PathVariable("id") String rawId,
                                                    @PathVariable("platform") String platform,
                                                    @PathVariable("openid") String openid) {
        long id = IdCodec.required(rawId, "id");
        bindingPort.unbind(currentTenant(), id, platform, openid);
        return ResponseEntity.ok(new ImBindingUnbindVo(true));
    }

    private static BizException notFound() {
        return BizException.of(CustomerCode.CUSTOMER_NOT_FOUND, 404);
    }

    private static long currentTenant() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0L : tid;
    }
}
