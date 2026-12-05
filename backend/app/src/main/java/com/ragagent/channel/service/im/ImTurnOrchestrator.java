package com.ragagent.channel.service.im;


import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.channel.api.SessionQaPort;
import com.ragagent.channel.api.SessionView;
import com.ragagent.channel.domain.ChannelSessionEntity;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.repository.ChannelSessionRepository;
import com.ragagent.channel.repository.ImChannelRepository;
import com.ragagent.channel.runtime.AdapterInterfaces.Adapter;
import com.ragagent.channel.runtime.AdapterInterfaces.StreamSender;
import com.ragagent.channel.runtime.Commands;
import com.ragagent.channel.runtime.Commands.CommandContext;
import com.ragagent.channel.runtime.Commands.CommandRegistry;
import com.ragagent.channel.runtime.Commands.CommandResult;
import com.ragagent.channel.runtime.ImCommandSet;
import com.ragagent.channel.runtime.ImFormat;
import com.ragagent.channel.runtime.ImRedisRuntime;
import com.ragagent.channel.runtime.ImRedisStore;
import com.ragagent.channel.runtime.ImTypes;
import com.ragagent.channel.runtime.IncomingMessage;
import com.ragagent.channel.runtime.QaQueue;
import com.ragagent.channel.runtime.ReplyMessage;
import com.ragagent.framework.event.EventBusFactory;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.redis.RedisPubSub;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.knowledge.api.parser.DocReaderParsePort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * IM 执行体核心。
 *
 * <h2>Redis 面（内存形态先行）</h2>
 * 以下能力当前为进程内实现，多实例部署换成 Redis 实现即可
 * （键名常量届时随 Redis 实现一并引入）：
 * <ul>
 *   <li>去重：进程内 map + TTL 清理；</li>
 *   <li>WS leader 选举：单实例恒 leader——不做 Redis SETNX 竞选；</li>
 *   <li>跨实例 /stop 标记与 inflight 映射：进程内 map；</li>
 *   <li>渠道配置 pub/sub：本进程内直接失效。</li>
 * </ul>
 */
@Service
public class ImTurnOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ImTurnOrchestrator.class);
    static final ObjectMapper JSON = JsonMappers.lenient();


    final ImChannelRepository channels;
    final ChannelSessionRepository channelSessions;
    final SessionQaPort sessionQaPort;
    final AgentLookup agentLookup;

    // ── 调谐参数 ─────────────────────────────────────────────────────────

    final ImQaRunner qaRunner;
    final ImStreamPipeline streamPipeline;
    final ImOutboundFormatter outboundFormatter;
    final ImSessionResolver sessionResolver;
    final ImQaRequests qaRequests;
    final ImAttachmentPreparer attachmentPreparer;
    /** 跨实例 /stop 全链路（与门面共享 inflight 表）。 */
    final ImTurnStopService stopService;
    /** 消息入口闸门：去重与限流（两张进程内回落表由本类独占）。 */
    final ImInboundGuard inboundGuard;
    /** IM 绑定入口（端口可缺席：裁剪部署不装配客户域）。 */
    private ImCustomerBindings customerBindings;
    /** IM ↔ 知识库域只读接面：命令的 KB/检索读取（附件不入库）。 */
    final ImKnowledgeBridge knowledgeBridge;
    /** 渠道运行时：adapter 注册表 + 生命周期 + 选主/配置广播。 */
    final ImChannelRuntime channelRuntime;

    private final CommandRegistry cmdRegistry = new CommandRegistry();
    private final QaQueue qaQueue;

    /** 运行中的渠道（channelId → 状态）。 */
    private final Map<String, ChannelState> channelStates = new ConcurrentHashMap<>();
    /** 在途请求（/stop 的本地取消面）。 */
    final Map<String, ImInflightEntry> inflight = new ConcurrentHashMap<>();

    /** 运行中的渠道状态。 */
    record ChannelState(ImChannelEntity channel, Adapter adapter,
            AtomicReference<Runnable> adapterStop) {
    }

    public ImTurnOrchestrator(ImChannelRepository channels, ChannelSessionRepository channelSessions,
            SessionQaPort sessionQaPort,
            EventBusFactory eventBusFactory,
            AgentLookup agentLookup,
            ImRedisRuntime redisRuntime,
            ImOutboundFormatter outboundFormatter,
            ImInboundGuard inboundGuard,
            ObjectProvider<DocReaderParsePort> docReaders,
            @Value("${im.workers:5}") int workers,
            @Value("${im.max-queue:50}") int maxQueue,
            @Value("${im.max-per-user:3}") int maxPerUser,
            @Value("${im.global-max-workers:0}") int globalMaxWorkers) {
        this.channels = channels;
        this.channelSessions = channelSessions;
        this.sessionQaPort = sessionQaPort;
        this.agentLookup = agentLookup;
        this.outboundFormatter = outboundFormatter;
        this.sessionResolver = new ImSessionResolver(channelSessions, sessionQaPort);
        this.qaRequests = new ImQaRequests(agentLookup, sessionQaPort);
        this.attachmentPreparer = new ImAttachmentPreparer(docReaders);
        ImRedisStore store = redisRuntime.store();
        RedisPubSub pubSub = redisRuntime.pubSub();
        this.qaQueue = new QaQueue(workers, maxQueue, maxPerUser,
                task -> executeQueuedTask((ImQaTask) task.attach()), store, globalMaxWorkers, null);
        this.qaQueue.start();
        this.stopService = new ImTurnStopService(store, qaQueue, inflight, () -> streamManagerRef);
        this.inboundGuard = inboundGuard;
        this.knowledgeBridge = new ImKnowledgeBridge();
        this.streamPipeline = new ImStreamPipeline(qaRequests, sessionQaPort, outboundFormatter,
                stopService, this::runFallbackNonStream, eventBusFactory);
        this.qaRunner = new ImQaRunner(qaRequests, attachmentPreparer, outboundFormatter,
                stopService, streamPipeline, eventBusFactory);
        this.channelRuntime = new ImChannelRuntime(channels, channelStates, qaQueue,
                store, pubSub, this::handleMessage);
        ImCommandSet.registerDefaults(this.cmdRegistry,
                knowledgeBridge.kbLister(), knowledgeBridge.knowledgeSearcher());
        if (pubSub != null) {
            channelRuntime.startChannelConfigSubscriber();
        }
    }

    // ── 附件异步入库 ────────────────────────────────────────────────────────

    private long channelTenantIdOrThrow(String channelId) {
        ChannelState st = channelStates.get(channelId);
        if (st != null) {
            return st.channel().getTenantId();
        }
        ImChannelEntity ch = channels.getByIdAny(optionalId(channelId));
        if (ch == null) {
            throw new IllegalStateException("channel not found: " + channelId);
        }
        return ch.getTenantId();
    }

    // ── 消息入口 ─────────────────────────────────────────────────────────

    /**
     * IM 消息总入口：去重 → 限长 → 适配器解析 → 限流 → 空消息提示 → 会话解析 →
     * 命令分派 → QA 排队。全程绑定渠道租户的合成身份
     * （{@code im_user:<platform>:<openid>} + viewer 最小权限——
     * 组织共享 KB 的解析要求非空 UserID；按 openid 隔离保证记忆不串人）。
     */
    public void handleMessage(IncomingMessage msg, String channelId) {
        TenantContextSnapshot previous =
                TenantContextSnapshot.capture();
        TenantScope.run(previous, () -> runHandleMessage(msg, channelId));
    }

    private void runHandleMessage(IncomingMessage msg, String channelId) {
        if (TenantContext.currentTenantId() == null) {
            // 回调线程无认证上下文——绑渠道租户（QA 管线的仓库查询要求租户在上下文）。
            long tid = channelTenantIdOrThrow(channelId);
            ImPrincipals.bind(tid, msg.platform, msg.userId);
        }
        if (msg.messageId != null && !msg.messageId.isEmpty() && inboundGuard.isDuplicate(msg.messageId)) {
            log.info("[IM] Skipping duplicate message: {}", msg.messageId);
            return;
        }
        String contentKey = msg.platform + "|" + channelId + "|" + msg.userId + "|" + msg.chatId
                + "|" + msg.content;
        if (inboundGuard.isDuplicateContent(contentKey)) {
            log.info("[IM] Skipping duplicate content within 5s: user={} chat={}", msg.userId, msg.chatId);
            return;
        }
        // 限长（按 code point 计）
        if (msg.content.codePointCount(0, msg.content.length()) > ImFormat.MAX_CONTENT_LENGTH) {
            log.warn("[IM] Message too long, truncating to {}", ImFormat.MAX_CONTENT_LENGTH);
            msg.content = msg.content.substring(0,
                    msg.content.offsetByCodePoints(0, ImFormat.MAX_CONTENT_LENGTH));
        }

        ChannelState state = channelStates.get(channelId);
        Adapter adapter = state == null ? null : state.adapter();
        if (adapter == null) {
            ImChannelEntity ch = channels.getById(optionalId(channelId));
            if (ch == null) {
                throw new IllegalStateException("channel not found: " + channelId);
            }
            channelRuntime.startChannel(ch);
            state = channelStates.get(channelId);
            adapter = state == null ? null : state.adapter();
            if (adapter == null) {
                throw new IllegalStateException(
                        "channel adapter not available after start: " + channelId);
            }
        }
        ImChannelEntity channel = state.channel();

        String threadId = ImTypes.SESSION_MODE_THREAD.equals(channel.getSessionMode())
                ? msg.threadId : "";

        boolean isBind = customerBindings != null && customerBindings.looksLike(msg.content);
        boolean isCommand = cmdRegistry.isRegistered(msg.content) || isBind;
        if (!isCommand && !inboundGuard.rateLimitAllow(ImInboundGuard.makeRateKey(channelId, msg.userId, msg.chatId, threadId))) {
            log.warn("[IM] Rate limited: channel={} user={} chat={}", channelId, msg.userId, msg.chatId);
            sendReplyQuiet(adapter, msg, new ReplyMessage("您的消息发送过于频繁，请稍后再试。", false, true));
            return;
        }

        if (isBind) {
            String status = customerBindings.bind(channel.getTenantId(), msg.platform,
                    msg.userId, msg.content);
            sendReplyQuiet(adapter, msg, new ReplyMessage(bindReply(status), false, true));
            return;
        }

        if (ImTypes.MESSAGE_TYPE_FILE.equals(msg.messageType)
                || ImTypes.MESSAGE_TYPE_IMAGE.equals(msg.messageType)) {
            msg.content = ImFormat.fileMessageQAContent(msg);
        }
        var empty = emptyIncomingMessageReply(msg);
        if (empty.present()) {
            sendReplyQuiet(adapter, msg, new ReplyMessage(empty.hint(), false, true));
            return;
        }

        long tenantId = channel.getTenantId();
        String agentId = channel.getAgentId() == null ? "" : channel.getAgentId();

        // 会话解析（租户已在上下文；ChannelSession/Session 另带显式租户列）。
        ChannelSessionEntity channelSession =
                resolveSession(msg, tenantId, agentId, channelId, channel.getSessionMode());
        AgentLookup.AgentView agent = agentId.isEmpty() ? null
                : agentLookup.view(agentId, "zh-CN");

        Commands.ParseResult cmd = cmdRegistry.parse(msg.content);
        if (cmd.matched()) {
            handleCommand(cmd.command(), cmd.args(), msg, adapter, channel, channelSession,
                    agent);
            return;
        }
        if (Commands.looksLikeCommand(msg.content)) {
            sendReplyQuiet(adapter, msg,
                    new ReplyMessage("未知指令，发送 `/help` 查看所有可用指令。", false, true));
            return;
        }

        SessionView session = sessionQaPort.getSession(IdCodec.format(channelSession.getSessionId()));
        if (session == null) {
            // 会话被删：回收陈旧映射并重解析
            channelSessions.softDelete(channelSession.getId(), OffsetDateTime.now());
            channelSession = resolveSession(msg, tenantId, agentId, channelId,
                    channel.getSessionMode());
            session = sessionQaPort.getSession(IdCodec.format(channelSession.getSessionId()));
            if (session == null) {
                throw new IllegalStateException(
                        "get session (retry): " + IdCodec.format(channelSession.getSessionId()));
            }
        }

        String userKey = ImFormat.makeUserKey(channelId, msg.userId, msg.chatId, threadId);
        QaQueue.QaRequest req = new QaQueue.QaRequest(userKey, msg);
        ImQaTask task = new ImQaTask(msg, session, agent, adapter, channel, channelId, userKey);
        task.bindCustomer(customerBindings == null ? ""
                : customerBindings.customerId(tenantId, msg.platform, msg.userId));
        task.bind(req);
        req.attach(task);
        try {
            qaQueue.enqueue(req);
        } catch (QaQueue.RejectedException e) {
            log.warn("[IM] Queue rejected: user={} reason=", msg.userId, e);
            sendReplyQuiet(adapter, msg,
                    new ReplyMessage("当前排队较多，请稍后再试。", false, true));
        }
    }


    /** 绑定指令回执：只回状态，不泄露客户身份。 */
    private static String bindReply(String status) {
        return switch (status == null ? "" : status) {
            case "ok" -> "绑定成功，本 IM 账号将与客户账号共用记忆。";
            case "not_found" -> "绑定码无效，请在控制台重新生成。";
            case "expired" -> "绑定码已过期，请在控制台重新生成。";
            case "used" -> "绑定码已被使用，请重新生成。";
            case "already_bound" -> "该 IM 账号已绑定其他客户，请先在控制台解绑。";
            default -> "绑定功能未启用。";
        };
    }

    /** 空消息的提示语（按原始消息类型给出指引）。 */
    record EmptyHint(String hint, boolean present) {
    }

    static EmptyHint emptyIncomingMessageReply(IncomingMessage msg) {
        if (msg == null || !msg.content.strip().isEmpty()) {
            return new EmptyHint("", false);
        }
        boolean hasAttachment = ImTypes.MESSAGE_TYPE_FILE.equals(msg.messageType)
                || ImTypes.MESSAGE_TYPE_IMAGE.equals(msg.messageType)
                || !msg.fileKey.strip().isEmpty();
        if (hasAttachment) {
            return new EmptyHint("", false);
        }
        String rawType = msg.extra == null ? ""
                : java.util.Optional.ofNullable(msg.extra.get("raw_msgtype")).orElse("").strip().toLowerCase();
        return switch (rawType) {
            case "audio" -> new EmptyHint("未能识别这条语音中的文字内容。请改用纯文本发送，或再说一遍。", true);
            case "video" -> new EmptyHint("暂不支持视频消息。请改用纯文本发送；图片或文件请单独发送。", true);
            default -> new EmptyHint("未能识别这条消息中的文字内容。请改用纯文本发送；图片或文件请单独发送。", true);
        };
    }

    ChannelSessionEntity resolveSession(IncomingMessage msg, long tenantId, String agentId,
            String imChannelId, String sessionMode) {
        return sessionResolver.resolveSession(msg, tenantId, agentId, imChannelId, sessionMode);
    }


    // ── 命令执行 ─────────────────────────────────────────────────────────

    void handleCommand(Commands.ImCommand cmd, List<String> args, IncomingMessage msg,
            Adapter adapter, ImChannelEntity channel, ChannelSessionEntity channelSession,
            AgentLookup.AgentView agent) {
        CommandContext cmdCtx = new CommandContext();
        cmdCtx.incoming = msg;
        cmdCtx.session = channelSession;
        cmdCtx.tenantId = channel.getTenantId();
        cmdCtx.agentName = agent == null ? "" : agent.name();
        cmdCtx.agent = agent;
        cmdCtx.channelOutputMode = channel.getOutputMode() == null ? "" : channel.getOutputMode();

        CommandResult result;
        try {
            result = cmd.execute(cmdCtx, args);
        } catch (Exception e) {
            log.error("[IM] Command /{} error", cmd.name(), e);
            sendReplyQuiet(adapter, msg,
                    new ReplyMessage("抱歉，执行指令时出现了异常，请稍后再试。", false, true));
            return;
        }

        if (result.action == Commands.ACTION_CLEAR && channelSession != null) {
            // 软删当前映射：下条 IM 消息解析出全新会话。
            channelSessions.softDelete(channelSession.getId(), OffsetDateTime.now());
        } else if (result.action == Commands.ACTION_STOP) {
            stopService.doLocalStop(channel, msg, channelSession);
        }

        boolean sent = false;
        if (!"full".equals(channel.getOutputMode()) && adapter instanceof StreamSender streamer) {
            try {
                sendStreamReply(msg, streamer, result.content);
                sent = true;
            } catch (Exception e) {
                log.warn("[IM] Stream reply for command /{} failed, falling back", cmd.name(), e);
            }
        }
        if (!sent) {
            sendReplyQuiet(adapter, msg, new ReplyMessage(result.content, false, true));
        }
        log.info("[IM] Command /{} executed: channel={} user={} action={}",
                cmd.name(), channel.getId(), msg.userId, result.action);
    }

    // ── 跨实例 /stop 的对外面（实现在 ImTurnStopService） ────────────────────

    /** 执行前 /stop 检查。实现见 {@link ImTurnStopService#checkAndClearStopMarker}。 */
    boolean checkAndClearStopMarker(String userKey) {
        return stopService.checkAndClearStopMarker(userKey);
    }

    /** 在途登记（assistant message 创建后调用）。实现见 {@link ImTurnStopService#bindInflight}。 */
    void bindInflight(ImQaAttach attach, String assistantMessageId) {
        stopService.bindInflight(attach, assistantMessageId);
    }

    /** 在途映射退场（QA 结束调用）。实现见 {@link ImTurnStopService#unbindInflight}。 */
    void unbindInflight(String userKey) {
        stopService.unbindInflight(userKey);
    }

    /** 绑定入口走 setter 注入：构造器参数面已满（队列/运行时/解析器显式装配）。 */
    @Autowired(required = false)
    public void setCustomerBindings(ImCustomerBindings bindings) {
        this.customerBindings = bindings;
    }

    private volatile StreamManager streamManagerRef;

    /** StreamManager 延迟接（避免与 stream 包的装配环；测试可注 stub）。 */
    public void setStreamManager(StreamManager sm) {
        this.streamManagerRef = sm;
    }

    void sendStreamReply(IncomingMessage msg, StreamSender streamer, String content)
            throws Exception {
        outboundFormatter.sendStreamReply(msg, streamer, content);
    }

    /** QA 输入束（qaRequest 的业务字段 + 在途登记句柄）。 */

    void runFallbackNonStream(ImQaAttach attach, ImAttachmentPreparer.Prepared prepared) {
        qaRunner.runFallbackNonStream(attach, prepared);
    }    String formatIMOutboundAnswerOrFallback(String raw) {
        return outboundFormatter.formatIMOutboundAnswerOrFallback(raw);
    }

    String formatIMOutboundAnswerOrFallback(String raw, boolean rendersImages) {
        return outboundFormatter.formatIMOutboundAnswerOrFallback(raw, rendersImages);
    }

    String cleanIMContent(String content) {
        return outboundFormatter.cleanIMContent(content);
    }

    String cleanIMContent(String content, boolean rendersImages) {
        return outboundFormatter.cleanIMContent(content, rendersImages);
    }


    void sendReplyQuiet(Adapter adapter, IncomingMessage msg, ReplyMessage reply) {
        outboundFormatter.sendReplyQuiet(adapter, msg, reply);
    }


    /** 队列 worker 入口（构造期 lambda 读字段，避免 qaQueue↔qaRunner 构造环）。 */
    private void executeQueuedTask(ImQaTask task) {
        qaRunner.executeQARequest(task);
    }

    /** 外部渠道 ID → bigint；空/非法返回 null。 */
    private static Long optionalId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "channelId");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
