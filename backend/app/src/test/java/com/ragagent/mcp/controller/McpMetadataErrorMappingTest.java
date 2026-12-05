package com.ragagent.mcp.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.ragagent.framework.error.BizException;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.service.McpMetadataException;
import org.junit.jupiter.api.Test;

/**
 * 目录快照异常 → HTTP 文案的映射。
 *
 * <p>钉子：OAuth 授权场景**不得**落到刷新的通用文案
 * （"Failed to refresh MCP tools. Check the connection and try again."）——
 * 该场景必须保留 OAuth 授权提示，不能落到通用文案。</p>
 */
class McpMetadataErrorMappingTest {

    @Test
    void oauthRequiredKeepsActionableMessage() {
        BizException mapped = McpServiceController.mcpMetadataAppError(
                McpMetadataException.oauthRequired("authorization required"), true);

        assertEquals(McpCode.METADATA_OAUTH_REQUIRED.code(), mapped.appError().businessCode(),
                "OAuth 授权必须走专用可操作文案的码");
        assertNotEquals(McpCode.METADATA_REFRESH_FAILED.code(), mapped.appError().businessCode(),
                "不得回落通用刷新文案的码");
    }
}
