/**
 * 检索引擎域（库式，无 HTTP 面）：{@code engine/} 驱动与注册，{@code hybrid/} 混合检索编排，
 * {@code spi/} 外部实现端口（store 目录/知识来源/租户设置），{@code api/} 对外契约。
 *
 * <p>本域不 import app 业务域；chunk 回查经 {@code spi.KnowledgeSearchSource}。</p>
 */
package com.ragagent.retrieval;
