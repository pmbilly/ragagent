package com.ragagent.framework.persistence;


import com.ragagent.framework.tenant.TenantScope;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 在受控的数据库 system 作用域里执行一段代码，退出时精确恢复原作用域。
 *
 * <p>语义（与 {@link TenantScope} 的区别）：Java 身份完全不动，只切换数据库身份；
 * 嵌套 A → system → B 时按快照恢复，不做 clear；异常路径同样恢复。</p>
 *
 * <p>与 {@link IgnoreTenant} 的关系：注解是同一机制的声明式入口；无 Spring 代理
 * （自调用、private、非 Bean）时必须显式用本类。</p>
 */
public final class TenantSystemScope {

    private TenantSystemScope() {
    }

    /** 允许受检异常的执行体。 */
    @FunctionalInterface
    public interface CheckedSupplier<T> {
        T get() throws Throwable;
    }

    public static void run(String purpose, Runnable body) {
        Objects.requireNonNull(body, "body");
        call(purpose, () -> {
            body.run();
            return null;
        });
    }

    public static <T> T call(String purpose, Supplier<T> body) {
        try {
            return callChecked(purpose, body::get);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("系统通道执行失败：" + purpose, e);
        }
    }

    public static <T> T callChecked(String purpose, CheckedSupplier<T> body) throws Throwable {
        String normalized = requirePurpose(purpose);
        Objects.requireNonNull(body, "body");
        TenantDatabaseScope.State previous = TenantDatabaseScope.snapshot();
        TenantDatabaseScope.enterSystem(normalized);
        TenantDatabaseBinding.rebind();
        try {
            return body.get();
        } finally {
            TenantDatabaseScope.restore(previous);
            TenantDatabaseBinding.rebind();
        }
    }

    private static String requirePurpose(String purpose) {
        String normalized = purpose == null ? "" : purpose.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("系统通道必须写明 purpose");
        }
        return normalized;
    }
}
