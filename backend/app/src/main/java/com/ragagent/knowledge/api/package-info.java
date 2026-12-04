/**
 * knowledge 域对外契约。
 *
 * <p>按能力分组的根包契约在 {@code api/text}、{@code api/parser}、{@code api/prompt}、
 * {@code api/image}；知识库/分块/目录等专门契约在 {@code api/kb}、{@code api/chunk}、
 * {@code api/catalog}、{@code api/wiki}。</p>
 */
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.knowledge.api;
