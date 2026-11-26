package com.ragagent.framework.persistence;

import com.ragagent.framework.tenant.TenantContext;

/**
 * 数据库租户作用域：与 Java 身份（{@link TenantContext}）分开的数据库身份。
 *
 * <p>取值只有两种：</p>
 * <ul>
 * <li>{@code NORMAL}——{@code app.tenant_id} = {@link TenantContext#currentTenantId()}
 * 的正整数值；无上下文时为空串（普通租户表得到空集合，不会变成全量）。</li>
 * <li>{@code SYSTEM}——受控跨租户通道，只能经 {@link TenantSystemScope} 或
 * {@link IgnoreTenant} 进入，永不来自请求头。</li>
 * </ul>
 *
 * <p>0 与负数不是系统通道：它们在 {@code NORMAL} 下被归一成空串。</p>
 */
public final class TenantDatabaseScope {

    /** 数据库作用域模式。 */
    public enum Mode { NORMAL, SYSTEM }

    /** 一次作用域快照（嵌套恢复用）。 */
    record State(Mode mode, String purpose) { }

    private static final ThreadLocal<State> STATE = new ThreadLocal<>();

    private TenantDatabaseScope() {
    }

    public static Mode currentMode() {
        State state = STATE.get();
        return state == null ? Mode.NORMAL : state.mode();
    }

    public static boolean isSystem() {
        return currentMode() == Mode.SYSTEM;
    }

    /** 当前系统通道用途；非系统作用域返回空串。 */
    public static String currentPurpose() {
        State state = STATE.get();
        return state == null || state.mode() != Mode.SYSTEM ? "" : state.purpose();
    }

    /** 写入 {@code app.tenant_id} 的值：system / 正整数 / 空串。 */
    public static String settingValue() {
        if (isSystem()) {
            return "system";
        }
        Long tenantId = TenantContext.currentTenantId();
        return tenantId == null || tenantId <= 0 ? "" : Long.toString(tenantId);
    }

    static State snapshot() {
        return STATE.get();
    }

    static void enterSystem(String purpose) {
        STATE.set(new State(Mode.SYSTEM, purpose));
    }

    static void restore(State state) {
        if (state == null) {
            STATE.remove();
        } else {
            STATE.set(state);
        }
    }
}
