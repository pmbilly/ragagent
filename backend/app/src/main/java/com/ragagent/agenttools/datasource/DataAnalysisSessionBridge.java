package com.ragagent.agenttools.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agentengine.api.ToolRequest;
import com.ragagent.modelruntime.api.ToolResult;

/**
 * DataAnalysisTool 包内面的公开桥。
 *
 * <p>{@code DataAnalysisSession} 是 {@code agenttools.api} 的公开接口，而
 * {@link DataAnalysisTool#loadFromKnowledge} 是 {@code agenttools.datasource} 的包私有方法
 * （只能由本包触达）——本文件公开「本包 → 适配器」的三个调用点，
 * {@link DataAnalysisSessionFactoryAdapter} 实现接口并经本桥调用工具。</p>
 */
public final class DataAnalysisSessionBridge {

    private DataAnalysisSessionBridge() {}

    /** 触达包私有 loadFromKnowledge。 */
    public static DataAnalysisTool.TableSchema loadFromKnowledge(DataAnalysisTool tool,
            DataAnalysisTool.KnowledgeData knowledge) {
        return tool.loadFromKnowledge(knowledge);
    }

    /** execute 本就 public；桥内把 JsonNode args 包成 ToolRequest。 */
    public static ToolResult execute(DataAnalysisTool tool, JsonNode args) {
        return tool.execute(ToolRequest.of(args));
    }

    /** cleanup 本就 public。 */
    public static void cleanup(DataAnalysisTool tool) {
        tool.cleanup();
    }
}
