/**
 * 模型面契约载荷的 Jackson 装配（mixin 与注册表）。
 *
 * <p>原本在 {@code platform.web}，随模型面契约归位到本模块；经 {@code JsonModuleProvider}
 * 由 {@code JsonMappers} 自动发现，{@code platform} 不再认识模型面契约类型。</p>
 */
package com.ragagent.modelruntime.json;
