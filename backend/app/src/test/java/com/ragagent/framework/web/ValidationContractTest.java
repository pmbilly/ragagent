package com.ragagent.framework.web;


import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.TestSchema;
import com.ragagent.auth.api.UserPreferences;
import com.ragagent.auth.domain.Tenant;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.mapper.TenantMapper;
import com.ragagent.auth.mapper.TenantMemberMapper;
import com.ragagent.auth.mapper.UserMapper;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全局参数校验异常的 400 契约：信封形态 {@code {success:false, error:{code:1001001011,
 * message, details}}}，message/details 按请求语言渲染——无 Accept-Language 头 =
 * en-US 默认（D1 偏离后的默认语言），显式 zh-CN 得中文。探针端点仅存在于 test 源码。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ValidationContractTest.ProbeController.class)
class ValidationContractTest {

    private static final long TENANT = 10002L;
    private static final String EMAIL = "validation-contract@ragagent.test";
    private static final String BCRYPT =
            "$2a$10$9U3ZmqQkmCqoQUZapJ1Txe5puo70IHlrnyZnSdE9LO/HUagt5exnK";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private TenantMapper tenantMapper;
    @Autowired
    private TenantMemberMapper memberMapper;
    private final ObjectMapper m = JsonMappers.lenient();
    private String owner;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        Tenant tenant = new Tenant();
        tenant.setId(TENANT);
        tenant.setName("validation-contract-tenant");
        tenant.setStatus("active");
        tenantMapper.insert(tenant);
        User user = new User();
        user.setId("validation-owner");
        user.setUsername("vowner");
        user.setEmail(EMAIL);
        user.setPasswordHash(BCRYPT);
        user.setTenantId(TENANT);
        user.setIsActive(true);
        user.setPreferences(new UserPreferences());
        userMapper.insert(user);
        TenantMember member = new TenantMember();
        member.setUserId("validation-owner");
        member.setTenantId(TENANT);
        member.setRole("owner");
        member.setStatus("active");
        memberMapper.insert(member);
        try {
            MvcResult r = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/api/admin/v1/auth/login")
                            .contentType("application/json")
                            .content("{\"email\":\"" + EMAIL + "\",\"password\":\"Passw0rd!\"}"))
                    .andReturn();
            owner = "Bearer " + m.readTree(r.getResponse().getContentAsString()).path("data").get("token").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void cleanup() {
        TestSchema.resetData(jdbc);
    }

    @RestController
    @RequestMapping("/test-only/validation")
    static class ProbeController {
        @PostMapping("/body")
        String body(@NonNullBody @RequestBody @Valid SampleRequest req) {
            return "ok";
        }

        @GetMapping("/page")
        String page(@Valid @ModelAttribute PageParams params) {
            return "ok";
        }

        record SampleRequest(@NotBlank String url, @Min(1) @Max(100) Integer page_size) {
        }
    }

    private JsonNode errorOf(MvcResult r) throws Exception {
        JsonNode body = m.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        return body.path("error");
    }

    @Test
    void blankFieldYieldsFieldLevelDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"\",\"page_size\":5}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode err = errorOf(r);
        assertThat(err.path("code").asInt()).isEqualTo(FrameworkCode.VALIDATION.code());
        assertThat(err.path("message").asText()).isEqualTo("Invalid request parameters");
        assertThat(err.path("details").asText()).isEqualTo("url: must not be blank");

        // 显式 zh-CN 得中文（默认语言切换到 en-US 后中文仍可达）
        MvcResult zh = mockMvc.perform(post("/test-only/validation/body")
                .header("Authorization", owner).header("Accept-Language", "zh-CN")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"\",\"page_size\":5}")).andReturn();
        assertThat(errorOf(zh).path("message").asText()).isEqualTo("请求参数不合法");
        assertThat(errorOf(zh).path("details").asText()).isEqualTo("url: 不能为空");
    }

    @Test
    void outOfRangeYieldsRangeDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://x\",\"page_size\":0}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(errorOf(r).path("details").asText()).isEqualTo("page_size: must be greater than or equal to 1");
    }

    @Test
    void emptyBodyYieldsEmptyBodyDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(errorOf(r).path("details").asText()).isEqualTo("Request body must not be blank");
    }

    @Test
    void malformedJsonYieldsMalformedDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\": 1.5")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode err = errorOf(r);
        assertThat(err.path("code").asInt()).isEqualTo(FrameworkCode.VALIDATION.code());
        boolean malformed = "Malformed request body".equals(err.path("details").asText())
                || err.path("details").asText().startsWith("url:");
        assertThat(malformed).isTrue();
    }

    @Test
    void wrongFieldTypeYieldsFieldDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://x\",\"page_size\":\"abc\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(errorOf(r).path("details").asText()).isEqualTo("page_size: type mismatch");
    }

    @Test
    void literalNullBodyYieldsEmptyBodyDetails() throws Exception {
        MvcResult r = mockMvc.perform(post("/test-only/validation/body").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("null")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(errorOf(r).path("details").asText()).isEqualTo("Request body must not be blank");
    }

    @Test
    void pageParamTypeMismatchYieldsPaginationMessage() throws Exception {
        MvcResult r = mockMvc.perform(get("/test-only/validation/page?page=abc").header("Authorization", owner)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode err = errorOf(r);
        assertThat(err.path("message").asText()).isEqualTo("Invalid pagination parameters");
        assertThat(err.path("details").asText()).isEqualTo("page: type mismatch");
    }

    @Test
    void pageOutOfRangeYieldsPaginationMessage() throws Exception {
        MvcResult r = mockMvc.perform(get("/test-only/validation/page?page=0").header("Authorization", owner)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(errorOf(r).path("message").asText()).isEqualTo("Invalid pagination parameters");
    }
}
