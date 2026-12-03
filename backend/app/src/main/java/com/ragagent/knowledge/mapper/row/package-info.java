/**
 * MyBatis 查询投影（非实体、非 Domain）：只在 Mapper 的自定义结果映射中使用。
 *
 * <p>投影不暴露到 api；端口边界统一转换为 {@code api} 记录。新增投影先确认不是领域类型。</p>
 */
package com.ragagent.knowledge.mapper.row;
