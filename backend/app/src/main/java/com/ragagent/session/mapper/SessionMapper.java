package com.ragagent.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.framework.persistence.PgJsonTypeHandler;
import com.ragagent.session.domain.conversation.EmbedVisitorSessionRow;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.dto.SessionListItem;
import com.ragagent.session.dto.SessionListQuery;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * sessions 的 MyBatis-Plus 基础仓储。
 *
 * <p><b>为什么软删除是手写的 UPDATE 而不是 {@code @TableLogic}</b>：约定 定下的做法——
 * datetime 逻辑删除值在 MyBatis-Plus 各版本行为敏感，显式条件语义确定。所以：
 * 每条 SELECT 自带 {@code deleted_at IS NULL}，删除一律 {@code UPDATE ... SET deleted_at}。</p>
 *
 * <p><b>为什么 {@code update_last_request_state} 单独一个方法</b>：它刻意绕开常规 Update 路径，**只写 agent_config + updated_at**，
 * 不碰 title/description——两个方法不能合并。</p>
 */
@Mapper
public interface SessionMapper extends BaseMapper<Session> {

    /**
     * 读取会话绑定的 IM 平台。
     *
     * <p>SQL：{@code im_channel_sessions ics JOIN sessions s ON s.id = ics.session_id
     * WHERE ics.session_id = ? AND s.tenant_id = ? LIMIT 1}。</p>
     *
     * <p><b>刻意不加软删除条件</b>：任何映射（活的或被清掉的）都表明这个会话
     * 来自 IM——所以 {@code im_channel_sessions.deleted_at} 不筛。{@code sessions} 那张表
     * 是内连接且只取 platform 列，也不筛。</p>
     *
     * @return 平台名；没有映射行时返回 null，由仓储归一为 ""
     */
    @Select("SELECT ics.platform FROM im_channel_sessions AS ics "
            + "JOIN sessions AS s ON s.id = ics.session_id "
            + "WHERE ics.session_id = #{sessionId} AND s.tenant_id = #{tenantId} LIMIT 1")
    String selectImPlatform(@Param("tenantId") long tenantId, @Param("sessionId") String sessionId);

    /**
     * 会话存在性（沙箱绑定回收用，
     * "session 行还在吗"语义：tenant + id + 软删过滤）。生命周期协调器在回收
     * 孤儿绑定时调用——会话已消失才允许删除 provider 资源。
     */
    @Select("SELECT COUNT(1) FROM sessions "
            + "WHERE tenant_id = #{tenantId} AND id = #{sessionId} AND deleted_at IS NULL")
    long countSessionExists(@Param("tenantId") long tenantId, @Param("sessionId") String sessionId);



    /**
     * 写 {@code agent_config}（承载 {@code SessionLastRequestState}）+ {@code updated_at}。
     *
     * <p>jsonb 列必须显式挂 {@code PgJsonTypeHandler}：MyBatis-Plus 的 {@code UpdateWrapper.set()}
     * 走的是无名参数，类型处理器不会生效，PG 会以 "column is of type jsonb but expression is of
     * type character varying" 拒绝。</p>
     *
     * <p>{@code state} 为 null 时写 SQL NULL，
     * 故用 {@code jdbcType=OTHER} 让 PG 接受 jsonb 列的 NULL。</p>
     *
     * <p>{@code userScoped}：按人裁剪开关——{@code userId} 非空时才加
     * {@code (user_id = ? OR user_id IS NULL OR user_id = '')}。</p>
     */
    @Update("<script>"
            + "UPDATE sessions SET "
            + "agent_config = #{state, typeHandler=com.ragagent.framework.persistence.PgJsonTypeHandler, "
            + "jdbcType=OTHER}, "
            + "updated_at = #{updatedAt} "
            + "WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted_at IS NULL "
            + "<if test='userScoped'>"
            + "  AND (user_id = #{userId} OR user_id IS NULL OR user_id = '')"
            + "</if>"
            + "</script>")
    int updateLastRequestState(@Param("tenantId") long tenantId,
                               @Param("id") String id,
                               @Param("state") Object state,
                               @Param("updatedAt") java.time.OffsetDateTime updatedAt,
                               @Param("userScoped") boolean userScoped,
                               @Param("userId") String userId);

    // ── 列表查询 ──────────

    /**
     * 列表查询的 FROM + WHERE，两条 SQL（count / rows）共用一份。
     *
     * <p>注意几处刻意的写法：</p>
     * <ul>
     *   <li>{@code ics.id IS NULL} 的 {@code web}/{@code embed} 桶、以及
     *       {@code d.description} 的 NOT LIKE——**软删除的 IM 映射也要算数**
     *       （一个曾经绑过 IM 的会话就属于那个平台，/clear 会软删映射并另起会话）。</li>
     *   <li>{@code s.deleted_at IS NULL} 手写：这条查询走的是 {@code Table(...)}，
     *       框架的自动软删不会介入。</li>
     *   <li>{@code keyword} 的 LIKE 转义（{@code \%} / {@code \_} / {@code \\}）在仓储层
     *       做好再传进来（{@code escapeLikeKeyword} 之后拼 {@code %...%}）。</li>
     * </ul>
     */
    String PAGED_FROM_WHERE = """
            FROM sessions AS s
            LEFT JOIN im_channel_sessions ics ON ics.session_id = s.id
            <where>
              s.tenant_id = #{q.tenantId} AND s.deleted_at IS NULL
              <if test="q.userId != null and q.userId != ''">
                AND (s.user_id = #{q.userId} OR s.user_id IS NULL OR s.user_id = '')
              </if>
              AND (s.description IS NULL OR s.description NOT LIKE #{skillMarker})
              <if test="keywordLike != null">
                AND <choose>
                  <when test="postgres">s.title ILIKE #{keywordLike}</when>
                  <otherwise>LOWER(s.title) LIKE LOWER(#{keywordLike})</otherwise>
                </choose>
              </if>
              <if test="src != null and src != ''">
                <choose>
                  <when test="src == 'api'">
                    AND (s.user_id LIKE #{apiTenantLike} OR s.user_id LIKE #{apiExternalLike})
                  </when>
                  <when test="src == 'web'">
                    AND (ics.id IS NULL AND (s.description = '' OR s.description NOT LIKE #{embedLike})
                         AND (s.user_id IS NULL
                              OR (s.user_id NOT LIKE #{apiTenantLike}
                                  AND s.user_id NOT LIKE #{apiExternalLike})))
                  </when>
                  <when test="src == 'embed'">
                    AND (ics.id IS NULL AND s.description LIKE #{embedLike})
                  </when>
                  <when test="channelDesc != null">
                    AND (ics.id IS NULL AND s.description = #{channelDesc})
                  </when>
                  <otherwise>
                    AND ics.platform = #{src}
                  </otherwise>
                </choose>
              </if>
              <if test="q.agentId != null and q.agentId != ''">
                AND ics.agent_id = #{q.agentId}
              </if>
            </where>
            """;

    /**
     * 列表总数。
     *
     * <p>用 {@code COUNT(DISTINCT s.id)} 而不是 {@code COUNT(*)}：LEFT JOIN 理论上可能
     * 扇出（当前不会发生；一旦"重映射已有会话"就需要加一行一会话的守卫）。</p>
     */
    @Select("<script>SELECT COUNT(DISTINCT s.id) " + PAGED_FROM_WHERE + "</script>")
    long countPaged(@Param("q") SessionListQuery q,
                    @Param("postgres") boolean postgres,
                    @Param("keywordLike") String keywordLike,
                    @Param("src") String src,
                    @Param("channelDesc") String channelDesc,
                    @Param("embedLike") String embedLike,
                    @Param("apiTenantLike") String apiTenantLike,
                    @Param("apiExternalLike") String apiExternalLike,
                    @Param("skillMarker") String skillMarker);

    /**
     * 列表数据页。
     *
     * <p>{@code agent_config} 必须显式挂 {@code PgJsonTypeHandler}：自定义 {@code @Select}
     * 的结果映射不会自动套实体的 {@code @TableField(typeHandler=...)}，得在 {@code @Results}
     * 里再声明一次，否则这一列会被当成裸字符串塞给 {@code SessionLastRequestState} 而炸。</p>
     *
     * <p>排序差异（{@code NULLS LAST}）用内联 {@code <if>} 表达，不用 {@code ${}} 拼接——
     * 少一处字符串注入面。</p>
     */
    @Select("<script>"
            + "SELECT s.id, s.tenant_id, s.title, s.description, s.user_id, s.is_pinned, "
            + "s.pinned_at, s.agent_config, s.created_at, s.updated_at, "
            + "s.deleted_at, "
            + "ics.platform AS im_platform, ics.chat_id AS im_chat_id, "
            + "ics.thread_id AS im_thread_id, ics.user_id AS im_user_id, "
            + "ics.agent_id AS im_agent_id, ics.im_channel_id AS im_channel_id "
            + PAGED_FROM_WHERE
            + "ORDER BY s.is_pinned DESC, s.pinned_at DESC "
            + "<if test='postgres'>NULLS LAST </if>"
            + ", s.updated_at DESC "
            + "LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    @Results({
            @Result(column = "id", property = "id", id = true),
            // ⚠️ is_pinned 必须显式映射：实体属性名是 pinned（字段名刻意去掉 is 前缀，
            // 见 Session.pinned 的注释），自动映射按 is_pinned → "isPinned" 找不到属性，
            // 列表里的置顶态会恒为 false（golden 契约测试抓到的真实缺陷）。
            @Result(column = "is_pinned", property = "pinned"),
            // jsonb 列要显式挂类型处理器（见方法注释）
            @Result(column = "agent_config", property = "lastRequestState",
                    typeHandler = PgJsonTypeHandler.class)
    })
    java.util.List<SessionListItem> queryPaged(
            @Param("q") SessionListQuery q,
            @Param("postgres") boolean postgres,
            @Param("keywordLike") String keywordLike,
            @Param("src") String src,
            @Param("channelDesc") String channelDesc,
            @Param("embedLike") String embedLike,
            @Param("apiTenantLike") String apiTenantLike,
            @Param("apiExternalLike") String apiExternalLike,
            @Param("skillMarker") String skillMarker,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * embed 访客的历史会话：渠道（description 等值）+ 访客 id，只列**有消息**的会话，
     * 按最后活动倒序，上限 {@code limit}。
     *
     * <p>{@code EXISTS messages} 走 {@code idx_messages_session_id}；会话侧过滤
     * （tenant + visitor + channel）选择性强，走 {@code idx_sessions_tenant_embed_visitor}。
     * 从未发言的空会话由此查询直接排除，调用方无需再筛。</p>
     */
    @Select("SELECT s.id AS id, s.title AS title, s.updated_at AS updatedAt "
            + "FROM sessions AS s "
            + "WHERE s.tenant_id = #{tenantId} AND s.deleted_at IS NULL "
            + "AND s.description = #{description} AND s.embed_visitor_id = #{visitorId} "
            + "AND EXISTS (SELECT 1 FROM messages m "
            + "WHERE m.session_id = s.id AND m.deleted_at IS NULL) "
            + "ORDER BY s.updated_at DESC, s.id DESC LIMIT #{limit}")
    List<EmbedVisitorSessionRow> listEmbedVisitorSessions(
            @Param("tenantId") long tenantId,
            @Param("description") String description,
            @Param("visitorId") String visitorId,
            @Param("limit") int limit);

    /**
     * 登录改归：本渠道（description）内该访客名下、尚无客户归属的会话改到客户名下。
     * 幂等：已归属客户的行不重复更新；返回改归行数。
     */
    @Update("UPDATE sessions SET customer_id = #{customerId}, embed_visitor_id = NULL, "
            + "updated_at = NOW() "
            + "WHERE tenant_id = #{tenantId} AND deleted_at IS NULL "
            + "AND description = #{description} AND embed_visitor_id = #{visitorId} "
            + "AND (customer_id = '' OR customer_id IS NULL)")
    int claimVisitorSessions(@Param("tenantId") long tenantId,
                             @Param("description") String description,
                             @Param("visitorId") String visitorId,
                             @Param("customerId") String customerId);

    /**
     * 登录客户的历史会话：渠道（description 等值）+ customer_id，只列**有消息**的会话，
     * 按最后活动倒序。走 {@code idx_sessions_tenant_customer}。
     */
    @Select("SELECT s.id AS id, s.title AS title, s.updated_at AS updatedAt "
            + "FROM sessions AS s "
            + "WHERE s.tenant_id = #{tenantId} AND s.deleted_at IS NULL "
            + "AND s.description = #{description} AND s.customer_id = #{customerId} "
            + "AND EXISTS (SELECT 1 FROM messages m "
            + "WHERE m.session_id = s.id AND m.deleted_at IS NULL) "
            + "ORDER BY s.updated_at DESC, s.id DESC LIMIT #{limit}")
    List<EmbedVisitorSessionRow> listEmbedCustomerSessions(
            @Param("tenantId") long tenantId,
            @Param("description") String description,
            @Param("customerId") String customerId,
            @Param("limit") int limit);

    /**
     * 按客户聚合活跃度：会话数（去重）、消息数、最后消息时间。
     *
     * <p>走 {@code idx_sessions_tenant_customer} 定位会话，再用 {@code idx_messages_session_id} 连消息；
     * 只统计未软删的会话与消息。</p>
     */
    @Select("<script>SELECT s.customer_id AS customerId, COUNT(DISTINCT s.id) AS sessionCount, "
            + "COUNT(m.id) AS messageCount, MAX(m.created_at) AS lastActiveAt "
            + "FROM sessions AS s LEFT JOIN messages m "
            + "ON m.session_id = s.id AND m.deleted_at IS NULL "
            + "WHERE s.tenant_id = #{tenantId} AND s.deleted_at IS NULL "
            + "AND s.customer_id IN <foreach collection='customerIds' item='cid' open='(' separator=',' close=')'>#{cid}</foreach> "
            + "GROUP BY s.customer_id</script>")
    List<CustomerActivityRow> selectActivityByCustomers(@Param("tenantId") long tenantId,
                                                        @Param("customerIds") List<String> customerIds);

    /** 该客户名下未删的会话 id（删除客户时用于级联软删消息）。 */
    @Select("SELECT id FROM sessions WHERE tenant_id = #{tenantId} AND customer_id = #{customerId} "
            + "AND deleted_at IS NULL")
    List<String> selectIdsByCustomer(@Param("tenantId") long tenantId,
                                     @Param("customerId") String customerId);

    /** 软删一批会话的消息（按 session_id 集合）。 */
    @Update("<script>UPDATE messages SET deleted_at = #{now} "
            + "WHERE session_id IN <foreach collection='sessionIds' item='sid' open='(' separator=',' close=')'>#{sid}</foreach> "
            + "AND deleted_at IS NULL</script>")
    int softDeleteMessagesBySessions(@Param("sessionIds") List<String> sessionIds,
                                     @Param("now") OffsetDateTime now);

    /** 软删该客户名下全部会话。 */
    @Update("UPDATE sessions SET deleted_at = #{now}, updated_at = #{now} "
            + "WHERE tenant_id = #{tenantId} AND customer_id = #{customerId} AND deleted_at IS NULL")
    int softDeleteByCustomer(@Param("tenantId") long tenantId,
                             @Param("customerId") String customerId,
                             @Param("now") OffsetDateTime now);
}
