package com.ragagent.initialization.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** 文本关系抽取结果：nodes 为空时显式输出 null，relations 恒为数组。 */
public record TextRelationResponse(List<Node> nodes, List<Edge> relations) {

    /** 节点：name/chunks/attributes 为空时省略。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Node(String name, List<String> chunks, List<String> attributes) {
    }

    /** 关系：node1/node2/type 为空时省略。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Edge(String node1, String node2, String type) {
    }
}
