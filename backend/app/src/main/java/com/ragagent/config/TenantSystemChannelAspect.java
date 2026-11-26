package com.ragagent.config;

import com.ragagent.framework.persistence.IgnoreTenant;
import com.ragagent.framework.persistence.TenantSystemScope;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * {@link IgnoreTenant} 的执行面：进入受控 system 数据库作用域，退出精确恢复。
 *
 * <p>优先级高于事务（事务先开则连接已借出，此时由
 * {@code TenantAwareDataSource.rebindCurrentTransaction()} 在现有连接上重写）。</p>
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class TenantSystemChannelAspect {

    @Around("@annotation(ignoreTenant)")
    public Object around(ProceedingJoinPoint pjp, IgnoreTenant ignoreTenant) throws Throwable {
        return TenantSystemScope.callChecked(ignoreTenant.purpose(), pjp::proceed);
    }
}
