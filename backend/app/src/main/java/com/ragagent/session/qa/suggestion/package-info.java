/**
 * 消息建议面：{@code MessageSuggestionService}（建议生成的编排与落库）、
 * {@code MessageSuggestionPipeline}（候选收集、证据与排序管线）与请求入口。
 *
 * <p>外部对本面的引用只有回合收尾（{@code QaTurnFinalizer}）一处；
 * 它对域内的引用只有 {@code MessageService}。</p>
 */
package com.ragagent.session.qa.suggestion;
