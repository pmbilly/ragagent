package com.ragagent.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.auth.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 邮箱查重口径：大小写与首尾空白不构成「不同账号」——否则邀请/登录会
 * 对着同一行数据报「该邮箱尚未注册」。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserEmailLookupTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserRepository repo;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        jdbc.update("""
                INSERT INTO users (id, username, email, password_hash, tenant_id, is_active)
                VALUES (?, ?, ?, ?, NULL, TRUE)
                """, 7001L, "billy", "cnbilly@qq.com", "x");
    }

    @Test
    void findEmailIgnoresCaseAndSurroundingSpaces() {
        User found = repo.findByEmail("  CNBilly@QQ.com ");

        assertThat(found).isNotNull();
        assertThat(found.getId()).isEqualTo(7001L);
    }

    @Test
    void unknownEmailStillReturnsNull() {
        assertThat(repo.findByEmail("nobody@example.com")).isNull();
    }
}
