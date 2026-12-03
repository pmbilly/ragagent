package com.ragagent.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.controller.vo.MembershipVo;
import com.ragagent.auth.controller.vo.UserInfoVo;
import com.ragagent.framework.jsonbind.JsonMappers;
import org.junit.jupiter.api.Test;

/**
 * 认证响应的对象 ID 必须是十进制字符串，而不是 JSON number。
 *
 * <p>雪花 ID 超过 JS 的 2^53 安全整数范围；一旦以 number 输出，前端解析后会丢失精度，
 * 导致 tenantId 对比失败（表现为“刚注册 owner 账号进入设置提示权限不足”）。</p>
 */
class UserIdJsonTest {

    private static final long USER_ID = 2128298767250284546L;
    private static final long TENANT_ID = 2128298766956683266L;

    @Test
    void userEntitySerializesObjectIdsAsStrings() {
        User user = new User();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setUsername("cnbilly");
        user.setEmail("cnbilly@qq.com");

        JsonNode json = JsonMappers.lenient().valueToTree(user);

        assertThat(json.get("id").isTextual()).isTrue();
        assertThat(json.get("id").asText()).isEqualTo(Long.toString(USER_ID));
        assertThat(json.get("tenantId").isTextual()).isTrue();
        assertThat(json.get("tenantId").asText()).isEqualTo(Long.toString(TENANT_ID));
    }

    @Test
    void membershipAndUserInfoSerializeTenantIdAsString() {
        JsonNode membership = JsonMappers.lenient().valueToTree(
                new MembershipVo(Long.toString(TENANT_ID), "cnbilly's Workspace", "owner"));
        assertThat(membership.get("tenantId").isTextual()).isTrue();
        assertThat(membership.get("tenantId").asText()).isEqualTo(Long.toString(TENANT_ID));

        JsonNode info = JsonMappers.lenient().valueToTree(new UserInfoVo(
                Long.toString(USER_ID), "cnbilly", "cnbilly@qq.com", "", Long.toString(TENANT_ID),
                true, false, false, null, null, null));
        assertThat(info.get("tenantId").isTextual()).isTrue();
        assertThat(info.get("tenantId").asText()).isEqualTo(Long.toString(TENANT_ID));
    }
}
