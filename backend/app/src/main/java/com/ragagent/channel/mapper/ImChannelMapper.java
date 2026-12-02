package com.ragagent.channel.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.channel.domain.ChannelWithAgent;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.domain.ImCredentialsTypeHandler;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * im_channels 仓储（列集见 migrations 000021/000023/000024/000028）。
 *
 * <p><b>读路径必须显式 resultMap</b>：自定义 {@code @Select} 不读 {@code @TableField} 的
 * typeHandler（那是 MyBatis-Plus 给内置方法生成的），不声明就会把 credentials 的
 * {@code {"enc":...}} 密文原样吐给上层。故在读方法上统一引用 {@code imChannelMap}。</p>
 */
public interface ImChannelMapper extends BaseMapper<ImChannelEntity> {

    /** 按 id + 租户取一行（update/toggle 用）。 */
    @Select("SELECT * FROM im_channels WHERE id = #{id} AND tenant_id = #{tenantId} "
            + "AND deleted_at IS NULL")
    @Results(id = "imChannelMap", value = {
            @Result(column = "credentials", property = "credentials",
                    typeHandler = ImCredentialsTypeHandler.class)
    })
    ImChannelEntity getByIdAndTenant(@Param("id") Long id, @Param("tenantId") long tenantId);

    /** 按 id 取一行（回调面用）：无租户过滤。 */
    @Select("SELECT * FROM im_channels WHERE id = #{id} AND deleted_at IS NULL")
    @ResultMap("imChannelMap")
    ImChannelEntity getById(@Param("id") Long id);

    /** LoadAndStartChannels 的启动读取（enabled 且未软删）。 */
    @Select("SELECT * FROM im_channels WHERE enabled = TRUE AND deleted_at IS NULL")
    @ResultMap("imChannelMap")
    java.util.List<ImChannelEntity> listEnabled();

    /** 按 agent 列出，created_at DESC。 */
    @Select("SELECT * FROM im_channels WHERE agent_id = #{agentId} AND tenant_id = #{tenantId} "
            + "AND deleted_at IS NULL ORDER BY created_at DESC")
    @ResultMap("imChannelMap")
    List<ImChannelEntity> listByAgent(@Param("agentId") String agentId,
            @Param("tenantId") long tenantId);

    /**
     * 跨 agent 列表：LEFT JOIN custom_agents 回填 agent_name；
     * agent 被软删且非内建的行被排除；created_at DESC。返回投影行
     * {@link com.ragagent.channel.domain.ChannelWithAgent}（列名 snake → 属性 camel）。
     */
    @Select("<script>"
            + "SELECT CAST(c.id AS VARCHAR) AS \"id\", c.tenant_id AS \"tenant_id\", "
            + "c.agent_id AS \"agent_id\", "
            + "COALESCE(a.name, '') AS \"agent_name\", "
            + "c.platform AS \"platform\", c.name AS \"name\", c.enabled AS \"enabled\", "
            + "c.mode AS \"mode\", c.output_mode AS \"output_mode\", "
            + "c.session_mode AS \"session_mode\", c.bot_identity AS \"bot_identity\", "
            + "c.created_at AS \"created_at\", c.updated_at AS \"updated_at\" "
            + "FROM im_channels c LEFT JOIN custom_agents a "
            + "ON CAST(a.id AS VARCHAR) = c.agent_id AND a.tenant_id = c.tenant_id AND a.deleted_at IS NULL "
            + "WHERE c.tenant_id = #{tenantId} AND c.deleted_at IS NULL "
            + "<if test=\"builtinIds != null and builtinIds.size() > 0\">"
            + "AND (a.id IS NOT NULL OR c.agent_id IN "
            + "<foreach item='b' collection='builtinIds' open='(' separator=',' close=')'>#{b}</foreach>)"
            + "</if>"
            + "<if test=\"builtinIds == null or builtinIds.size() == 0\">AND a.id IS NOT NULL</if>"
            + " ORDER BY c.created_at DESC"
            + "</script>")
    List<ChannelWithAgent> listByTenantWithAgent(
            @Param("tenantId") long tenantId,
            @Param("builtinIds") List<String> builtinIds);

    /** bot_identity 查重（部分唯一索引的查询形态）。 */
    @Select("<script>SELECT * FROM im_channels WHERE bot_identity = #{botIdentity} "
            + "AND deleted_at IS NULL "
            + "<if test=\"excludeId != null\">AND id != #{excludeId}</if> "
            + "LIMIT 1</script>")
    @ResultMap("imChannelMap")
    ImChannelEntity findByBotIdentity(@Param("botIdentity") String botIdentity,
            @Param("excludeId") Long excludeId);

    /** 插入（前置列已由 service 备齐）。 */
    @Insert("INSERT INTO im_channels (id, tenant_id, agent_id, platform, name, enabled, mode, "
            + "output_mode, knowledge_base_id, bot_identity, session_mode, credentials, "
            + "created_at, updated_at) VALUES "
            + "(#{e.id}, #{e.tenantId}, #{e.agentId}, #{e.platform}, #{e.name}, #{e.enabled}, "
            + "#{e.mode}, #{e.outputMode}, #{e.knowledgeBaseId}, #{e.botIdentity}, #{e.sessionMode}, "
            + "#{e.credentials,typeHandler=com.ragagent.channel.domain.ImCredentialsTypeHandler}, "
            + "#{e.createdAt}, #{e.updatedAt})")
    void insertChannel(@Param("e") ImChannelEntity e);

    /** 全列更新（保存钩子算好的 bot_identity 一并落列）。 */
    @Update("UPDATE im_channels SET agent_id = #{e.agentId}, platform = #{e.platform}, "
            + "name = #{e.name}, enabled = #{e.enabled}, mode = #{e.mode}, "
            + "output_mode = #{e.outputMode}, knowledge_base_id = #{e.knowledgeBaseId}, "
            + "bot_identity = #{e.botIdentity}, session_mode = #{e.sessionMode}, "
            + "credentials = #{e.credentials,typeHandler=com.ragagent.channel.domain.ImCredentialsTypeHandler}, "
            + "updated_at = #{e.updatedAt} "
            + "WHERE id = #{e.id} AND deleted_at IS NULL")
    int saveChannel(@Param("e") ImChannelEntity e);

    /** 软删；影响 0 行 → 上层报 "channel not found"。 */
    @Update("UPDATE im_channels SET deleted_at = #{now} WHERE id = #{id} "
            + "AND tenant_id = #{tenantId} AND deleted_at IS NULL")
    int softDelete(@Param("id") Long id, @Param("tenantId") long tenantId,
            @Param("now") OffsetDateTime now);

    /** 按 agent 硬删仍未软删的行（agent 删除流程的依赖口）。 */
    @Delete("DELETE FROM im_channels WHERE agent_id = #{agentId} AND tenant_id = #{tenantId} "
            + "AND deleted_at IS NULL")
    int deleteHardByAgent(@Param("agentId") String agentId, @Param("tenantId") long tenantId);
}
