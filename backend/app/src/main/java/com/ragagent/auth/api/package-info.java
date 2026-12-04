/**
 * 认证 · 域内视图：{@link com.ragagent.auth.api.AuthUserErrors}（认证错误码与文案）。
 *
 * <p>跨域消费方应注入 {@code auth.api} 的端口（{@code AdminUserPort} /
 * {@code AdminUserCommandPort} / {@code UserLookupPort}）；端口实现位于 {@code auth.adapter}。
 * {@code CreateUserResult} 也在本面。</p>
 *
 * <p>依赖 {@code framework} 与 {@code auth}；入口 {@link com.ragagent.auth.api.AuthUserErrors}。</p>
 */
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.auth.api;
