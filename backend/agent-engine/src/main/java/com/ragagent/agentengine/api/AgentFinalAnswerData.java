package com.ragagent.agentengine.api;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.ragagent.framework.stream.TokenUsage;



/**
 * 最终答案流式数据。
 * 7 个 emit 点（ThinkPhase / ObservePhase / FinalizePhase）——
 * 最高危的 SSE 时序事件：同一 id 的分片在客户端重组（扣留键 = 类型 + NUL + 事件 id）。
 *
 * <p>零值输出 {@code {"content":"","done":false}}；{@code isFallback}
 * 为 true 才输出（无知识库命中的兜底回答标记）。</p>
 */

public class AgentFinalAnswerData {

    private static String orEmpty(String v) {
        return v == null ? "" : v;
    }


    private String content = "";

    /** false 恒输出（Done:true 是收尾标记） */
    private boolean done;

    /** 兜底回答（无知识库命中）标记；false 省略 */
    private boolean isFallback;

    /**
     * 本轮业务终态（null=正常 done；FAILED=异常收束）。
     *
     * <p>终态答案帧只表示“流已关闭”，不表示业务成功；收尾方必须看本字段，
     * 否则超时/ERROR+done 补的空终态帧会被当成成功。</p>
     */
    private String outcome;

    /**
     * 本轮 token 用量（内部事件字段，不进 SSE JSON）。
     *
     * <p>NORMAL 主链的流式插件把 usage 聚合后挂在这里，由轮收尾方落到
     * {@code messages.usage} 与用量账本；Agent 轮次已有自己的 complete 通道。</p>
     */
    @JsonIgnore
    private TokenUsage usage;

    public AgentFinalAnswerData() {
    }

    public AgentFinalAnswerData(String content, boolean done, boolean isFallback) {
        this.content = orEmpty(content);
        this.done = done;
        this.isFallback = isFallback;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String v) {
        this.content = orEmpty(v);
    }

    public boolean isDone() {
        return done;
    }

    public void setDone(boolean v) {
        this.done = v;
    }

    /** getter 也标注同名列：否则 Jackson 会把 isFallback() 拆成多余的 "fallback" 属性。 */
    public boolean isFallback() {
        return isFallback;
    }

    public void setIsFallback(boolean v) {
        this.isFallback = v;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String v) {
        outcome = v == null || v.isEmpty() ? null : v;
    }

    @JsonIgnore
    public TokenUsage getUsage() {
        return usage;
    }

    public void setUsage(TokenUsage v) {
        usage = v;
    }
}
