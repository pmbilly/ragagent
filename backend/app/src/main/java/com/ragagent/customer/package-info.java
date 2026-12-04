/**
 * C 端客户域：全局身份（passport）与租户内客户档案（customer）。
 *
 * <p><b>种类</b>：控制面<br>
 * <b>入口</b>：暂无 HTTP 面（客户自助与 {@code identify} 端点落地后补登记）<br>
 * <b>对外契约面</b>：无<br>
 * <b>依赖</b>：{@code platform}、{@code framework}。</p>
 */
@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {"audit :: api"})
package com.ragagent.customer;
