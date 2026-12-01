/**
 * 检索引擎驱动层：
 * <ul>
 *   <li>{@code EngineRegistry}/{@code EngineFactory}/{@code RetrieveEngineFactories}：注册表与工厂；</li>
 *   <li>{@code VectorStoreEngineCatalog}：控制面引擎规则与连通性探测；</li>
 *   <li>{@code VectorStoreService}：PG 索引写面（与读侧 PgVectorRepository 同源）；</li>
 *   <li>{@code pgvector}/{@code elasticsearch}/{@code milvus}：三种启用驱动；六种停用引擎源码保留但不装配。</li>
 * </ul>
 */
package com.ragagent.retrieval.engine;
