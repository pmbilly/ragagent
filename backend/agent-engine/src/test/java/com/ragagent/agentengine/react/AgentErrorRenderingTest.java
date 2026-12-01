package com.ragagent.agentengine.react;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agentengine.api.ToolRequest;
import com.ragagent.agentengine.tool.ErrorTexts;
import com.ragagent.agentengine.tool.ToolRegistry;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Agent 内部诊断渲染：注入 renderer 时业务码按英文文案输出（不回显 {@code code_<码>} key），
 * 未注入时保持迁移期静态口径。
 */
class AgentErrorRenderingTest {

    private static ErrorMessageRenderer renderer(String text) {
        return new ErrorMessageRenderer() {
            @Override
            public String render(AppError error, Locale locale) {
                return text;
            }

            @Override
            public String render(int businessCode, Locale locale, Object... args) {
                return text;
            }

            @Override
            public String wireText(Throwable err, Locale locale) {
                for (Throwable t = err; t != null; t = t.getCause()) {
                    if (t instanceof BizException biz && biz.hasBusinessCode()) {
                        return "error code: " + biz.appError().code()
                                + ", error message: " + text;
                    }
                }
                return BizException.wireText(err);
            }
        };
    }

    private static AgentTool failingTool(BizException error) {
        return new AgentTool() {
            @Override
            public String getName() {
                return "coded-failure";
            }

            @Override
            public String getDescription() {
                return "";
            }

            @Override
            public Object getParameters() {
                return Map.of("type", "object");
            }

            @Override
            public ToolResult execute(ToolRequest request) {
                throw error;
            }
        };
    }

    @Test
    void injectedRendererReplacesDerivedKeyWithEnglishText() {
        ToolRegistry registry = new ToolRegistry();
        registry.setErrorRenderer(renderer("resource not found"));
        registry.registerTool(failingTool(BizException.of(FrameworkCode.NOT_FOUND, 404)));

        ToolResult result = registry.executeTool("coded-failure", JsonMappers.toJsonNode(Map.of()));

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getError())
                .isEqualTo("error code: " + FrameworkCode.NOT_FOUND.code() + ", error message: resource not found");
    }

    @Test
    void missingRendererKeepsLegacyWireText() {
        ToolRegistry registry = new ToolRegistry();
        registry.registerTool(failingTool(BizException.of(FrameworkCode.NOT_FOUND, 404)));

        ToolResult result = registry.executeTool("coded-failure", JsonMappers.toJsonNode(Map.of()));

        assertThat(result.getError())
                .isEqualTo("error code: " + FrameworkCode.NOT_FOUND.code() + ", error message: code_1001001004");
    }

    @Test
    void errorTextsUsesEnglishLocaleAndFallsBackWithoutRenderer() {
        BizException coded = BizException.of(FrameworkCode.NOT_FOUND, 404);

        assertThat(ErrorTexts.wireText(coded, renderer("not found")))
                .isEqualTo("error code: " + FrameworkCode.NOT_FOUND.code() + ", error message: not found");
        assertThat(ErrorTexts.wireText(coded, null)).contains("code_1001001004");
    }
}
