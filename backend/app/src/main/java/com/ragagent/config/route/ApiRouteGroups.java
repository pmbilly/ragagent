package com.ragagent.config.route;

/**
 * REST 三组路由常量与组判定（REST 三组 API 实施方案 WP2）。
 *
 * <p>三组按调用主体拆分：</p>
 * <ul>
 *   <li>{@link #ADMIN} {@code /api/admin/v1} —— 控制台、后台登录用户与平台管理端点；</li>
 *   <li>{@link #VISITOR} {@code /api/v1} —— 挂件／H5 访客端点（Embed Token 通道）；</li>
 *   <li>{@link #OPEN} {@code /api/open/v1} —— API-Key 集成、开放资源与显式登记的平台回调。</li>
 * </ul>
 *
 * <p>供 AuthFilter、RoutePolicyInterceptor、WebConfig 与测试复用；不要复制三份
 * 前缀字符串，也不要把业务规则塞进 framework。{@link #VISITOR} 当前混放管理路由
 * 与访客路由，逐 operation 台账 scripts/api-route-migration.json 是路由归属的
 * 唯一权威；管理路由的目标组以台账为准。</p>
 */
public final class ApiRouteGroups {

    /** 后台管理组：JWT 用户（平台端点再要求 system admin）。 */
    public static final String ADMIN = "/api/admin/v1";
    /** 访客组：Embed／H5（现有混放面待逐域迁出）。 */
    public static final String VISITOR = "/api/v1";
    /** 开放组：API-Key（平台回调等显式登记的匿名端点也落此组）。 */
    public static final String OPEN = "/api/open/v1";

    private ApiRouteGroups() {
    }

    /** 请求 URI 是否落在三组之内（组外路径 = 引擎根基础设施：/files、/r/{token}、/health）。 */
    public static boolean inAnyGroup(String uri) {
        return groupOf(uri) != null;
    }

    /**
     * 组归属判定：前缀精确到段，避免 {@code /api/v1-evil/...} 这类相似前缀误判。
     *
     * @return 组前缀常量（{@link #ADMIN} / {@link #VISITOR} / {@link #OPEN}）；组外返回 {@code null}
     */
    public static String groupOf(String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.equals(ADMIN) || uri.startsWith(ADMIN + "/")) {
            return ADMIN;
        }
        if (uri.equals(OPEN) || uri.startsWith(OPEN + "/")) {
            return OPEN;
        }
        if (uri.equals(VISITOR) || uri.startsWith(VISITOR + "/")) {
            return VISITOR;
        }
        return null;
    }
}
