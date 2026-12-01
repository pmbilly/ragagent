/**
 * FAQ 面：导入受理/执行/校验/批次、条目读写、索引与形态。
 *
 * <p>成员：{@code FaqImportService}（受理与 running 互斥）、{@code FaqImportExecutionService}
 * （异步执行与终态收口）、{@code FaqImportValidator}（append/replace 校验）、
 * {@code FaqImportBatchService}（批次写入与结果落库）、{@code FaqEntryCommandService} /
 * {@code FaqEntryQueryService}、{@code FaqIndexWriter} / {@code FaqIndexRows} /
 * {@code FaqChunkCodec}。</p>
 *
 * <p><b>依赖方向</b>：受理 → 执行 → 校验/批次；批次与校验不反向依赖受理，
 * 全部协作者构造器注入。</p>
 */
package com.ragagent.knowledge.service.faq;
