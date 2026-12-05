package com.ragagent.channel.controller;

import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.controller.vo.EmbedPassportDeleteResultVo;
import com.ragagent.channel.dto.EmbedPassportDeleteRequest;
import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.customer.api.CustomerCode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户自助注销（挂件身份位预留）：默认关闭，开启后按平台级语义删除自然人的全部租户数据。
 *
 * <p>只接受登录客户票（CUSTOMER 主体）；匿名访客 403。关闭时端点仍存在并返回
 * {@code SELF_DELETE_DISABLED}（前端暂不开放入口）。</p>
 */
@RestController
@ApiResult
@Tag(name = "Embed Passport")
public class EmbedPassportController {

    private final CustomerAccountPort customerAccountPort;
    private final boolean selfDeleteEnabled;

    public EmbedPassportController(CustomerAccountPort customerAccountPort,
                                   @Value("${embed.self-delete-enabled:false}")
                                   boolean selfDeleteEnabled) {
        this.customerAccountPort = customerAccountPort;
        this.selfDeleteEnabled = selfDeleteEnabled;
    }

    @PostMapping("/api/v1/embed/{channelId}/passports/delete")
    public ResponseEntity<EmbedPassportDeleteResultVo> delete(
            @PathVariable("channelId") String channelId,
            @RequestBody(required = false) EmbedPassportDeleteRequest request) {
        if (!selfDeleteEnabled) {
            throw BizException.of(CustomerCode.SELF_DELETE_DISABLED, 403);
        }
        String customerId = TenantContext.currentEmbedCustomerId();
        Long tenantId = TenantContext.currentTenantId();
        if (customerId.isEmpty() || tenantId == null || tenantId <= 0) {
            throw BizException.of(ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED, 403);
        }
        EmbedPassportDeleteRequest body = request == null ? new EmbedPassportDeleteRequest(null) : request;
        try {
            CustomerAccountPort.SelfDeleteResult result =
                    customerAccountPort.deleteSelf(tenantId, customerId, body.reason());
            return ResponseEntity.ok(new EmbedPassportDeleteResultVo(result.alreadyDeleted(),
                    result.tenantsAffected(), result.memoriesErased(), result.sessionsDeleted()));
        } catch (CustomerAccountPort.CustomerNotFoundException e) {
            throw BizException.of(CustomerCode.CUSTOMER_NOT_FOUND, 404);
        }
    }
}
