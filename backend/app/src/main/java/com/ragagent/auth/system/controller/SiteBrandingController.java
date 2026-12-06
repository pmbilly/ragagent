package com.ragagent.auth.system.controller;

import com.ragagent.auth.system.controller.vo.SiteBrandingRespVo;
import com.ragagent.auth.system.service.SystemSettingService;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站点品牌配置的公共读面：登录页在认证之前就要展示标题、LOGO 与图标，因此无鉴权。
 *
 * <p>写侧复用 {@code /api/admin/v1/system/admin/settings/{key}}（Admin+），
 * 这里只读 {@code site.*} 四项，空值原样返回由前端回退内置资源。</p>
 */
@RestController
@ApiResult
@Tag(name = "System")
@RequestMapping("/api/v1/site")
public class SiteBrandingController {

    private final SystemSettingService settings;

    public SiteBrandingController(SystemSettingService settings) {
        this.settings = settings;
    }

    @GetMapping("/branding")
    public ResponseEntity<SiteBrandingRespVo> branding() {
        return ResponseEntity.ok(new SiteBrandingRespVo(
                settings.getString("site.title", "", ""),
                settings.getString("site.description", "", ""),
                settings.getString("site.logo", "", ""),
                settings.getString("site.icon", "", "")));
    }
}
