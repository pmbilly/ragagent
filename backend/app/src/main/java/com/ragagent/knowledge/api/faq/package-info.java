/**
 * FAQ 条目在 {@code chunks.metadata}（jsonb）中的结构与其 Jackson 读写（映射面）。
 *
 * <p>落库 JSON 即契约：字段名与序列化形状由金片测试钉住，改动需同步前端与检索对拍。</p>
 */
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.knowledge.api.faq;
