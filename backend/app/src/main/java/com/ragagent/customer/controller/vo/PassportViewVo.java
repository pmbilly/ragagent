package com.ragagent.customer.controller.vo;

import com.ragagent.customer.service.PassportAdminService;
import java.time.OffsetDateTime;

/**
 * 平台护照视图：标识只回脱敏值，不回原文。
 */
public record PassportViewVo(String passportId, String issuer, String status, String kind,
                             String countryCode, String identifierHash, String maskedIdentifier,
                             OffsetDateTime createdAt) {

    public static PassportViewVo from(PassportAdminService.PassportView view) {
        return new PassportViewVo(view.passportId(), view.issuer(), view.status(), view.kind(),
                view.countryCode(), view.identifierHash(), view.maskedIdentifier(), view.createdAt());
    }
}
