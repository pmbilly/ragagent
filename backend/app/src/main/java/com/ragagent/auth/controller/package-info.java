/**
 * auth 域控制器的 HTTP 端点与协作类。
 *
 * <p>租户目录三协作者已容器化迁往 {@code auth.service}（创建/CRUD 编排与 KV 分发），
 * KV 路由独立为 {@code TenantKVController}；本包不再承载 Service 实现或手工装配
 * （controller 包不承载 Service 的双棘轮规则锁定）。留在本包的非控制器文件是**表现层的一部分**：
 * {@code AuthRequestValidator} / {@code AuthDefaultTenantMode} 等；
 * {@code filter/} 子包是过滤器与 WS 认证 helper。</p>
 */
package com.ragagent.auth.controller;
