/**
 * 模型运行时 SPI：由外部（app 模型域 / 装配层）实现、引擎反向调用的只读端口。
 *
 * <p>{@code ModelCatalogReader} 提供模型行目录，{@code ModelFactsReader} 提供最小事实集；
 * 引擎实现只依赖这两个接口，不 import app 业务域。</p>
 */
package com.ragagent.modelruntime.spi;
