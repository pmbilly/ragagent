package com.ragagent.customer.controller;

import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.controller.vo.PassportDeleteResultVo;
import com.ragagent.customer.dto.PassportDeleteRequest;
import com.ragagent.customer.service.CustomerAccountService;
import com.ragagent.customer.service.CustomerLifecycleService;
import com.ragagent.customer.service.PassportAdminService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 宿主平台级注销（API Key 面）：删除本 issuer 下某自然人的全部租户数据并留痕。
 *
 * <p>issuer 收敛：只按 API Key 所属租户的 {@code tenant:<tenantId>} 域定位，
 * 不匹配（含跨品牌同名标识）返回 404，不暴露存在性；重复注销回 200 且
 * {@code alreadyDeleted=true}。</p>
 */
@RestController
@ApiResult
@Tag(name = "Passport Open")
public class PassportOpenController {

    private final PassportAdminService service;

    public PassportOpenController(PassportAdminService service) {
        this.service = service;
    }

    /** POST + body（标识不进 URL，避免日志/代理留明文）。 */
    @PostMapping("/api/open/v1/passports/delete")
    public ResponseEntity<PassportDeleteResultVo> delete(@RequestBody(required = false) PassportDeleteRequest request) {
        PassportDeleteRequest body = request == null
                ? new PassportDeleteRequest(null, null, null, null) : request;
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId <= 0) {
            throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
        }
        try {
            CustomerLifecycleService.DeleteOutcome outcome = service.deleteByIdentifier(
                    CustomerAccountService.issuerOf(tenantId, ""), body.kind(), body.countryCode(),
                    body.identifier(), body.reason());
            return ResponseEntity.ok(new PassportDeleteResultVo(outcome.alreadyDeleted(),
                    outcome.customersDeleted(), outcome.memoriesErased(), outcome.sessionsDeleted()));
        } catch (CustomerLifecycleService.PassportNotFoundException e) {
            throw BizException.of(CustomerCode.PASSPORT_NOT_FOUND, 404);
        }
    }
}
