package com.ragagent.mcp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.error.BizException;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.protocol.McpOAuthRequiredException;
import org.junit.jupiter.api.Test;

/**
 * 刷新失败归一：**"上游要求 OAuth 授权"的信号必须保留**。
 *
 * <p>实案（2026-10-03 点检）：tencent-docs 未授权时，元数据刷新只回通用文案
 * "Failed to refresh MCP tools. Check the connection and try again."，
 * 用户看不出要先去授权（真正原因只写在后端日志里）。</p>
 */
class McpMetadataOAuthSignalTest {

    @Test
    void oauthRequiredSignalSurvivesWrapping() {
        RuntimeException upstream = new RuntimeException("connect failed",
                new McpOAuthRequiredException(
                        "https://docs.qq.com/openapi/mcp/.well-known/oauth-protected-resource",
                        new RuntimeException("authorization required")));

        BizException normalized = McpMetadataService.refreshFailure(
                McpCode.METADATA_REFRESH_CONNECT_FAILED, upstream);

        assertTrue(normalized instanceof McpMetadataException,
                "应归一成 McpMetadataException（handler 才能按 Kind 映射）");
        assertEquals(McpMetadataException.Kind.OAUTH_REQUIRED,
                ((McpMetadataException) normalized).kind());
        assertEquals(McpCode.METADATA_OAUTH_REQUIRED.code(),
                normalized.appError().businessCode(), "OAuth required 走专用可操作文案的码");
    }

    @Test
    void genericFailureKeepsInternalSemantics() {
        BizException normalized = McpMetadataService.refreshFailure(
                McpCode.METADATA_REFRESH_CONNECT_FAILED, new RuntimeException("boom"));

        assertFalse(normalized instanceof McpMetadataException,
                "普通失败不改变语义（仍为普通 BizException，用户面由刷新兜底分支覆盖）");
        assertEquals(McpCode.METADATA_REFRESH_CONNECT_FAILED.code(),
                normalized.appError().businessCode());
    }
}
