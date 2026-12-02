/**
 * 数据源 · 服务：DataSourceService / KnowledgeTagAutoTagProvider / 知识桥等非同步协作面。
 *
 * <p>同步执行、结果落库与条目写入在 {@code service.sync}；入口仍是
 * {@link com.ragagent.datasource.service.DataSourceService}。</p>
 *
 * <p>依赖 {@code contract}、{@code platform}、{@code datasource}。</p>
 */
package com.ragagent.datasource.service;
