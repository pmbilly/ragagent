package com.ragagent.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.session.domain.conversation.EmbedVisitorSessionRow;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.dto.SessionListItem;
import com.ragagent.session.dto.SessionListQuery;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * sessions 的 MyBatis-Plus 基础仓储。
 *
 * <p>软删是显式 UPDATE：每条 SELECT 自带 {@code deleted_at IS NULL}。SQL 在
 * {@code resources/mapper/session/SessionMapper.xml}。</p>
 *
 * <p><b>跨域例外（已批准）</b>：{@code selectImPlatform/countPaged/queryPaged} 读
 * {@code im_channel_sessions}（channel 属主）。列表的 src/agent 过滤与展示依赖该 join，
 * 去 join 需 sessions 冗余列或专用读模型；本专项不改分页语义，登记为跨域 legacy。</p>
 */
@Mapper
public interface SessionMapper extends BaseMapper<Session> {

    /** 读取会话绑定的 IM 平台；没有映射行返回 null（仓储归一为 ""）。 */
    String selectImPlatform(@Param("tenantId") long tenantId, @Param("sessionId") long sessionId);

    /** 会话存在性（沙箱绑定回收用：tenant + id + 软删过滤）。 */
    long countSessionExists(@Param("tenantId") long tenantId, @Param("sessionId") long sessionId);

    /**
     * 会话归属本租户、本 owner 且未软删时，指定消息是否为 assistant（agent 抓取页授权锚点）。
     */
    long countAssistantInOwnedSession(@Param("sessionId") long sessionId,
                                      @Param("tenantId") long tenantId,
                                      @Param("userId") String userId,
                                      @Param("messageId") long messageId);

    /** 写 agent_config + updated_at（userScoped 时附加按人裁剪条件）。 */
    int updateLastRequestState(@Param("tenantId") long tenantId,
                               @Param("id") long id,
                               @Param("state") Object state,
                               @Param("updatedAt") OffsetDateTime updatedAt,
                               @Param("userScoped") boolean userScoped,
                               @Param("userId") String userId);

    /** 列表总数（COUNT DISTINCT，LEFT JOIN 理论扇出兜底）。 */
    long countPaged(@Param("q") SessionListQuery q,
                    @Param("postgres") boolean postgres,
                    @Param("keywordLike") String keywordLike,
                    @Param("src") String src,
                    @Param("channelDesc") String channelDesc,
                    @Param("embedLike") String embedLike,
                    @Param("apiTenantLike") String apiTenantLike,
                    @Param("apiExternalLike") String apiExternalLike,
                    @Param("skillMarker") String skillMarker);

    /** 列表数据页。 */
    List<SessionListItem> queryPaged(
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

    /** embed 访客历史会话（有消息，按最后活动倒序）。 */
    List<EmbedVisitorSessionRow> listEmbedVisitorSessions(
            @Param("tenantId") long tenantId,
            @Param("description") String description,
            @Param("visitorId") String visitorId,
            @Param("limit") int limit);

    /** 登录改归：访客名下尚无客户归属的会话改到客户名下（幂等）。 */
    int claimVisitorSessions(@Param("tenantId") long tenantId,
                             @Param("description") String description,
                             @Param("visitorId") String visitorId,
                             @Param("customerId") long customerId);

    /** 登录客户历史会话（有消息，按最后活动倒序）。 */
    List<EmbedVisitorSessionRow> listEmbedCustomerSessions(
            @Param("tenantId") long tenantId,
            @Param("description") String description,
            @Param("customerId") long customerId,
            @Param("limit") int limit);

    /** 按客户聚合活跃度。 */
    List<CustomerActivityRow> selectActivityByCustomers(@Param("tenantId") long tenantId,
                                                        @Param("customerIds") List<Long> customerIds);

    /** 该客户名下未删的会话 id。 */
    List<Long> selectIdsByCustomer(@Param("tenantId") long tenantId,
                                   @Param("customerId") long customerId);

    /** 软删一批会话的消息。 */
    int softDeleteMessagesBySessions(@Param("sessionIds") List<Long> sessionIds,
                                     @Param("now") OffsetDateTime now);

    /** 软删该客户名下全部会话。 */
    int softDeleteByCustomer(@Param("tenantId") long tenantId,
                             @Param("customerId") long customerId,
                             @Param("now") OffsetDateTime now);
}
