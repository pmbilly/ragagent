package com.ragagent.customer.controller;

import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.controller.vo.PassportViewVo;
import com.ragagent.customer.dto.PassportStatusRequest;
import com.ragagent.customer.service.CustomerLifecycleService;
import com.ragagent.customer.service.PassportAdminService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台风控面（系统管理员）：按标识查护照、启停护照。
 *
 * <p>跨 issuer 查询只回脱敏标识；启停后同一自然人在全部租户的换票/归建入口同时生效。</p>
 */
@RestController
@ApiResult
@Tag(name = "Passport Admin")
public class PassportAdminController {

    private final PassportAdminService service;

    public PassportAdminController(PassportAdminService service) {
        this.service = service;
    }

    /** 查询：{@code identifierHash} 与 {@code kind + identifier} 二选一。 */
    @GetMapping("/api/admin/v1/system/passports")
    public ResponseEntity<List<PassportViewVo>> search(
            @RequestParam(required = false) String identifierHash,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String countryCode,
            @RequestParam(required = false) String identifier) {
        return ResponseEntity.ok(service.search(identifierHash, kind, countryCode, identifier)
                .stream().map(PassportViewVo::from).toList());
    }

    /** 启停：body {@code {status, reason}}；不存在 404。 */
    @PutMapping("/api/admin/v1/system/passports/{id}/status")
    public ResponseEntity<PassportViewVo> setStatus(@PathVariable("id") String rawId,
                                                    @RequestBody(required = false) PassportStatusRequest request) {
        long id = IdCodec.required(rawId, "id");
        PassportStatusRequest body = request == null ? new PassportStatusRequest(null, null) : request;
        try {
            return ResponseEntity.ok(PassportViewVo.from(
                    service.setStatus(id, body.status(), body.reason())));
        } catch (CustomerLifecycleService.PassportNotFoundException e) {
            throw mismatchNotFound();
        }
    }

    private static BizException mismatchNotFound() {
        return BizException.of(CustomerCode.PASSPORT_NOT_FOUND, 404);
    }
}
