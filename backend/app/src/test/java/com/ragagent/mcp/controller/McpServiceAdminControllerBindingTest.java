package com.ragagent.mcp.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.web.DynamicJsonBody;
import com.ragagent.mcp.api.McpCode;
import org.junit.jupiter.api.Test;

/** updateMCPService 的请求体形态 400 文案钉子（原先 0 金片覆盖）。 */
class McpServiceAdminControllerBindingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void nonObjectBodyYieldsJsonTypeName() throws Exception {
        McpServiceAdminController ops = new McpServiceAdminController(null, null, null);
        assertThatThrownBy(() -> ops.updateMCPService("svc", new DynamicJsonBody(MAPPER.readTree("[1]"))))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(McpCode.REQUEST_BODY_NOT_OBJECT.code());
    }
}
