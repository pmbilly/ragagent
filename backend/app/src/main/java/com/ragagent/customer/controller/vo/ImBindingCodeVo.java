package com.ragagent.customer.controller.vo;

import java.time.OffsetDateTime;

/**
 * IM 绑定码签发结果：明文码只回显一次。
 */
public record ImBindingCodeVo(String code, OffsetDateTime expiresAt) {
}
