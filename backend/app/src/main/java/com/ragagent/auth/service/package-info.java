/**
 * 认证 · 服务：TenantInvitationService / TenantMemberService / TenantService…；
 * 租户目录三协作者（{@code TenantCreationService} 创建编排 /
 * {@code TenantManagementService} CRUD 编排 / {@code TenantConfigurationService}
 * KV 配置分发）也已容器化落本包，控制器（{@code TenantCatalogController} /
 * {@code TenantKVController}）只做 HTTP 形态。
 *
 * <p>依赖 {@code contract}、{@code platform}、{@code auth}、{@code tenant}；入口 {@link com.ragagent.auth.service.account.UserTokenService}。</p>
 */
package com.ragagent.auth.service;
