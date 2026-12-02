package com.ragagent.auth.controller.account;

import com.ragagent.auth.controller.vo.CurrentUserRespVo;
import com.ragagent.framework.web.ApiResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * open 组的身份自证入口：{@code GET /api/open/v1/auth/me}。
 *
 * <p>API-Key 主体探测"这把 Key 是谁"的唯一入口（任何有效 Key 都可读自己的身份）。
 * 直接委托 {@link AuthController#getCurrentUser()}——同一控制器方法、同一 Service，
 * 不复制装配逻辑；admin 组仍由 AuthController 自己的 {@code /api/admin/v1/auth/me}
 * 提供，两个前缀各自登记鉴权策略（open 组走 APIKeyRouteAuthorizer）。</p>
 */
@RestController
@RequestMapping("/api/open/v1/auth")
@ApiResult
public class AuthOpenController {

    private final AuthController delegate;

    public AuthOpenController(AuthController delegate) {
        this.delegate = delegate;
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUserRespVo> me() {
        return delegate.getCurrentUser();
    }
}
