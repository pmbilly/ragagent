package com.ragagent.session.qa.knowledge;

import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.PipelineEventType;
import java.util.List;

/**
 * 一轮 KnowledgeQA 的执行计划：已解析并冻结的 {@link ChatManage} 引用与已确定的
 * Pipeline 事件序列。
 *
 * <p><b>不可变性口径</b>：本对象的<b>字段/结构</b>不可变（final 字段 + 不可变事件列表）；
 * 不宣称整个计划深度不可变——{@code chatManage} 引用指向冻结后仍会被插件按管线语义
 * 读写的运行时状态。</p>
 *
 * <p>由 {@link QaExecutionPlanAssembler} 构造；消费方只有 {@code QaPipelineRunner}。
 * 请求级上下文（{@code SessionLookupScope} 标记 / 取消探针 ThreadLocal）不属于计划——
 * 属主仍是门面入口。</p>
 */
final class QaExecutionPlan {

    final ChatManage chatManage;
    final List<PipelineEventType> events;

    QaExecutionPlan(ChatManage chatManage, List<PipelineEventType> events) {
        this.chatManage = chatManage;
        this.events = List.copyOf(events);
    }

    ChatManage chatManage() {
        return chatManage;
    }

    List<PipelineEventType> events() {
        return events;
    }
}
