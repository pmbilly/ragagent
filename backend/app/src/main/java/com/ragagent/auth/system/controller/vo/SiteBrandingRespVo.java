package com.ragagent.auth.system.controller.vo;

/**
 * {@code GET /api/v1/site/branding} 的响应体（公共读）。
 *
 * <p>四项均可为空串：为空表示沿用前端内置的品牌资源，前端不覆盖默认值。图片项为
 * base64 data URI，由管理员在系统设置的「站点设置」上传。</p>
 */
public record SiteBrandingRespVo(String title, String description, String logo, String icon) {
}
