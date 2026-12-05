package com.ragagent.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.dev33.satoken.SaManager;
import com.ragagent.TestSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Sa-Token 装配边界（K6）：只装 JSON 模板 + DAO，不注册任何 Sa-Token Servlet filter
 * 或拦截器（鉴权仍由 AuthFilter / RoutePolicy 承担）。
 *
 * <p>该拦的拦：受保护路由无凭据仍 401；不该拦的不拦：白名单公开读仍 200。
 * 若将来误引 starter，其三个自动 filter 会让本测试的包名断言先红。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class SaTokenAutoConfigurationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    @Test
    void wiringInstallsStorageButNoServletSurface() {
        assertThat(SaManager.getSaTokenDao()).as("Sa-Token DAO 已装配").isNotNull();
        assertThat(SaManager.getSaJsonTemplate()).as("Sa-Token JSON 模板已装配").isNotNull();

        assertThat(context.getBeansOfType(FilterRegistrationBean.class).values())
                .as("不得出现 cn.dev33.satoken 的 Servlet filter（请求上下文/CORS/firewall）")
                .noneMatch(bean -> bean.getFilter().getClass().getName().startsWith("cn.dev33.satoken"));
    }

    @Test
    void protectedPathStillRejectsAndPublicReadStillPasses() throws Exception {
        mockMvc.perform(get("/api/v1/knowledgebases"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/v1/auth/config"))
                .andExpect(status().isOk());
    }
}
