package com.ragagent.agentmanagement.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.mapper.row.SkillReferenceRow;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * custom_agents CRUD。
 *
 * <p>软删以 {@code deleted_at IS NULL} 过滤表达。写路径走显式 SQL，config 列经
 * {@code JsonbRawStringTypeHandler}；读路径显式 CAST 成文本。SQL 在
 * {@code resources/mapper/agentmanagement/CustomAgentMapper.xml}。</p>
 */
@Mapper
public interface CustomAgentMapper extends BaseMapper<CustomAgentEntity> {

    /** id + tenant + 软删过滤。 */
    CustomAgentEntity getByIdAndTenant(@Param("id") Long id, @Param("tenantId") long tenantId);

    /** 按租户列出，created_at DESC。 */
    List<CustomAgentEntity> listByTenant(@Param("tenantId") long tenantId);

    /** 全列插入（调用方必须显式给雪花 ID）。 */
    void insertAgent(@Param("e") CustomAgentEntity e);

    /** 全列更新。 */
    int updateAgent(@Param("e") CustomAgentEntity e);

    /** 软删：UPDATE deleted_at。 */
    int softDelete(@Param("id") Long id, @Param("tenantId") long tenantId);

    /** 技能引用检查（本空间 + 内建 agent；all 模式或点名 name/slug）。 */
    List<SkillReferenceRow> listSkillReferences(@Param("tenantId") long tenantId,
                                                @Param("name") String name,
                                                @Param("slug") String slug);
}
