package com.ragagent.framework.persistence;

import com.ragagent.framework.tenant.TenantContext;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 受控的数据库 system 作用域：本次调用期间 {@code app.tenant_id} 置为 {@code system}。
 *
 * <p>它不是“关闭安全”：Java 身份（{@link TenantContext}）保持不变，仍用于审计与恢复；
 * 切换的只是数据库作用域。只允许标注在小的、公开的系统入口（Repository / 系统维护类）上，
 * 并写明 {@link #purpose()}。</p>
 *
 * <p>失效面（不会生效，必须改用 {@link TenantSystemScope#call}）：private 方法、
 * 同类自调用、非 Spring Bean。{@code SystemChannelRegistryTest} 会扫描用途清单。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface IgnoreTenant {

    /** 用途：登记进系统通道清单，说明“为什么需要跨租户”。 */
    String purpose();
}
