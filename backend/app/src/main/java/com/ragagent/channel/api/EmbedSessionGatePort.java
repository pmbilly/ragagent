package com.ragagent.channel.api;

/**
 * embed 渠道的**会话门**（L1）：会话归属视图、owner 补齐与渠道口径的会话计数。
 *
 * <p><b>为什么是端口</b>：embedchannel 此前直连 session 的 {@code SessionService}（域服务 ✗）、
 * {@code SessionRepository}（持久层 ✗）与 {@code Session} 实体 / {@code EmbedVisitorSessionRow}
 * 投影（实体出域 ✗），还要自己拼 {@code SessionOwnerIds.EMBED_SESSION_PREFIX} 的 owner 串 ✗。
 * 本端口把读写收回会话域实现（{@code session/adapter/EmbedSessionCatalogAdapter}），
 * 调用方只 import 本端口与视图。</p>
 *
 * <p><b>与生命周期端口的边界</b>：这里的三个方法都在**每请求**的 {@code ensureSession} 门校验
 * 或管理面统计上同步调用；创建 / 删除 / 列表 / 登录改归属用户动作，归
 * {@link EmbedSessionLifecyclePort}。</p>
 *
 * <p><b>分段说明</b>：QA 流、消息加载、建议与停止仍是 embedchannel 对 session controller 的
 * HTTP 委托 ✗（其中 QA 是 **servlet + SSE**、消息加载返回**实体列表**）—— 属"会话实体 → 视图"
 * 的 K 级重设计范畴，单独立刀。</p>
 */
public interface EmbedSessionGatePort {

    /** 会话归属视图（embed 校验用）；不存在 / 查询失败 ⇒ {@code null}。 */
    OwnershipView ownership(long tenantId, String sessionId);

    /** 补齐 owner（owner 串规则在实现内，不出域）；失败静默——调用方语义是"尽力而为"。 */
    void attachOwner(long tenantId, String channelId, String sessionId);

    /** embed 渠道来源的会话计数（{@code source=embed:channelId}）。 */
    long countSessions(long tenantId, String channelId);

    /**
     * 会话归属视图（与 {@code Session} 实体同名同义）。客户/访客 id 是会话归属校验的依据：
     * 调用方凭身份（客户票或访客头）比对这两个字段，不匹配按 404 处理。
     */
    record OwnershipView(Long tenantId, String description, String userId,
                         String embedVisitorId, String customerId) {
    }
}
