package com.ragagent.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** {@link SaTokenWiring} 的 DAO 注入三分支：有则装、缺省回落、生产强制缺失即失败。 */
class SaTokenWiringTest {

    private SaTokenDao before;

    @BeforeEach
    void saveGlobalDao() {
        before = SaManager.getSaTokenDao();
    }

    @AfterEach
    void restoreGlobalDao() {
        // SaManager 是静态全局：本类直接 new 装配类，测完必须还原，避免污染同 JVM 的其他测试
        SaManager.setSaTokenDao(before);
    }

    @Test
    @DisplayName("DAO 存在：注入 SaManager")
    void installsDaoWhenPresent() {
        SaTokenDao dao = mock(SaTokenDao.class);

        new SaTokenWiring(provider(dao), false);

        assertThat(SaManager.getSaTokenDao()).isSameAs(dao);
    }

    @Test
    @DisplayName("DAO 缺失且未强制：回落进程内默认（测试档语义）")
    void fallsBackWhenOptional() {
        new SaTokenWiring(provider(null), false);

        assertThat(SaManager.getSaTokenDao()).isNotNull();
    }

    @Test
    @DisplayName("DAO 缺失且 sa-token-redis-required=true：启动失败（防升级静默退化）")
    void failsFastWhenRequiredAndMissing() {
        assertThatThrownBy(() -> new SaTokenWiring(provider(null), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sa-token-redis-required");
    }

    /** ObjectProvider 桩：只实现 {@code getIfAvailable}，其余方法不被本装配类触达。 */
    private static ObjectProvider<SaTokenDao> provider(SaTokenDao dao) {
        return new ObjectProvider<>() {
            @Override
            public SaTokenDao getIfAvailable() {
                return dao;
            }

            @Override
            public SaTokenDao getObject() {
                throw new NoSuchElementException("no dao");
            }
        };
    }
}
