package com.ragagent.channel.api;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * embed 渠道的**会话生命周期**（L1）：访客/客户会话的创建、历史列表、删除与登录改归。
 *
 * <p>与 {@link EmbedSessionGatePort} 的边界：本端口只在用户动作（新建对话、打开历史、
 * 删除会话、登录改归）时调用，不在每请求的门校验路径上。</p>
 *
 * <p>实现仍在会话域（{@code session/adapter/EmbedSessionCatalogAdapter}）：owner 串规则、
 * 描述标记与查询口径都不出域；调用方只 import 本端口与列表视图。</p>
 */
public interface EmbedSessionLifecyclePort {

    /**
     * 建访客会话并落库：空标题 + {@code marker} 描述 + 访客 id，并补齐 owner。
     *
     * @param channelId 渠道 id（owner 串用）
     * @param marker    会话描述标记（＝ embed 侧 {@code embedSessionDescription(channelId)}；格式归 embed 侧所有）
     * @return 新会话 id
     */
    String createVisitorSession(long tenantId, String channelId, String marker, String visitorId);

    /** 登录客户的会话（归属记 customer_id；匿名访客走上面那条）。 */
    String createCustomerSession(long tenantId, String channelId, String marker, String customerId);

    /** 访客历史会话行（按最后活动倒序，上限 {@code limit}）。 */
    List<VisitorSessionRow> visitorSessions(long tenantId, String marker, String visitorId, int limit);

    /** 登录客户的历史会话。 */
    List<VisitorSessionRow> customerSessions(long tenantId, String marker, String customerId, int limit);

    /** 删除登录客户名下的会话（归属校验同访客版本）。 */
    boolean deleteCustomerSession(long tenantId, String marker, String customerId, String sessionId);

    /**
     * 删除本访客在本渠道下的某个会话（软删）。
     *
     * @return true=确实删除；false=会话不属于该访客/渠道或已删除（调用方按 404 处理）
     */
    boolean deleteVisitorSession(long tenantId, String marker, String visitorId, String sessionId);

    /**
     * 登录改归：把本渠道内该访客名下、尚无客户归属的会话改到客户名下
     * （写入 {@code customer_id} 并清空 {@code embed_visitor_id}），幂等。
     *
     * @return 本次改归的会话数
     */
    int claimVisitorSessions(long tenantId, String marker, String customerId, String visitorId);

    /** 访客历史会话的列表行（列表渲染三字段）。 */
    record VisitorSessionRow(String id, String title, OffsetDateTime updatedAt) {
    }
}
