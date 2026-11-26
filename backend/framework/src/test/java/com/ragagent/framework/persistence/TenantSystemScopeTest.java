package com.ragagent.framework.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 系统作用域：取值推导、嵌套恢复、异常恢复、重绑时机。 */
class TenantSystemScopeTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        TenantDatabaseScope.restore(null);
        TenantDatabaseBinding.clear();
    }

    @Test
    @DisplayName("NORMAL：正整数租户 → 该值；null/0/负数 → 空串")
    void normalSettingValue() {
        assertThat(TenantDatabaseScope.settingValue()).isEmpty();

        TenantContext.set(42L, null, null, false, null, false);
        assertThat(TenantDatabaseScope.settingValue()).isEqualTo("42");

        TenantContext.set(0L, null, null, false, null, false);
        assertThat(TenantDatabaseScope.settingValue()).isEmpty();

        TenantContext.set(-3L, null, null, false, null, false);
        assertThat(TenantDatabaseScope.settingValue()).isEmpty();
    }

    @Test
    @DisplayName("SYSTEM：置 system，Java 身份不动，退出精确恢复")
    void systemScopeRestores() {
        TenantContext.set(7L, null, null, false, "u1", false);
        List<String> seen = new ArrayList<>();

        TenantSystemScope.run("测试用途", () -> {
            seen.add(TenantDatabaseScope.settingValue());
            seen.add(TenantDatabaseScope.currentPurpose());
            seen.add(String.valueOf(TenantContext.currentTenantId()));
        });

        assertThat(seen).containsExactly("system", "测试用途", "7");
        assertThat(TenantDatabaseScope.settingValue()).isEqualTo("7");
        assertThat(TenantDatabaseScope.currentPurpose()).isEmpty();
    }

    @Test
    @DisplayName("嵌套：A → system → B 退出后回到 A，不是 clear")
    void nestedRestoresPrevious() {
        TenantContext.set(11L, null, null, false, null, false);

        TenantSystemScope.run("外层", () -> {
            assertThat(TenantDatabaseScope.settingValue()).isEqualTo("system");
            TenantSystemScope.run("内层", () ->
                    assertThat(TenantDatabaseScope.currentPurpose()).isEqualTo("内层"));
            assertThat(TenantDatabaseScope.settingValue()).isEqualTo("system");
        });

        assertThat(TenantDatabaseScope.settingValue()).isEqualTo("11");
    }

    @Test
    @DisplayName("异常路径同样恢复；空 purpose 直接拒绝")
    void exceptionRestores() {
        TenantContext.set(5L, null, null, false, null, false);

        assertThatThrownBy(() -> TenantSystemScope.run("失败用例", () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(TenantDatabaseScope.settingValue()).isEqualTo("5");
        assertThatThrownBy(() -> TenantSystemScope.run("  ", () -> { }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("purpose");
    }

    @Test
    @DisplayName("进入/退出各触发一次事务内重绑")
    void rebindOnEnterAndExit() {
        AtomicInteger rebinds = new AtomicInteger();
        TenantDatabaseBinding.register(rebinds::incrementAndGet);

        TenantSystemScope.run("重绑用例", () -> { });

        assertThat(rebinds).hasValue(2);
    }
}
