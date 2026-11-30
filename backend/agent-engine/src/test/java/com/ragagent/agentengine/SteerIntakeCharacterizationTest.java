package com.ragagent.agentengine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.agentengine.api.SteerSink;
import com.ragagent.agentengine.api.UserMessageInjectedData;
import com.ragagent.agentengine.domain.AgentState;
import com.ragagent.agentengine.tool.ToolRegistry;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventHandler;
import com.ragagent.framework.event.EventType;
import com.ragagent.modelruntime.api.ChatMessage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * WP2 前置表征：steer drain 的失败、重试、顺序与事件契约（在当前生产实现上先钉住）。
 *
 * <p>主表征经包内入口 {@code engine.drainSteerMessages(...)} 驱动（签名本批不变，
 * 生产改造前后测试主体不改调用方式）。poll 异常、null 返回、逐事件持久化结果与
 * 参数记录用测试内窄替身，不改共享 {@code Engine46bStubSupport.FakeSteerSink} 的
 * 既有 Golden 语义。顺序证明用共享顺序表连接 persist/messages.add/pending.add/event，
 * 不依赖日志、sleep 或真实模型。</p>
 */
class SteerIntakeCharacterizationTest {

    private static final String SESSION = "sess";
    private static final String MESSAGE = "msg";

    // ── 测试内窄替身 ──────────────────────────────────────────

    /** 可编程 SteerSink：记录 poll/persist 参数与身份，按脚本返回，可注入异常。 */
    static final class RecordingSteerSink implements SteerSink {
        final List<String> pollCalls = new ArrayList<>();
        final List<String> persistCalls = new ArrayList<>();
        /** persist 收到的 mentionedItems（引用身份对账）。 */
        final List<Object> mentionedItemsSeen = new ArrayList<>();
        /** steerId → 返回行 id（缺省成功 "user-row-<id>"；置 null/"" 模拟失败）。 */
        final Map<String, String> persistResults = new LinkedHashMap<>();
        RuntimeException pollFailure;
        RuntimeException persistFailure;
        List<Map<String, Object>> queue = new ArrayList<>();
        boolean returnNullFromPoll;
        final List<Object> sharedOrder;

        RecordingSteerSink() {
            this(null);
        }

        RecordingSteerSink(List<Object> sharedOrder) {
            this.sharedOrder = sharedOrder;
        }

        @Override
        public List<Map<String, Object>> pollSteer(String sessionId, String messageId, int lastOffset) {
            pollCalls.add(sessionId + "|" + messageId + "|" + lastOffset);
            if (sharedOrder != null) {
                sharedOrder.add("poll");
            }
            if (pollFailure != null) {
                throw pollFailure;
            }
            if (returnNullFromPoll) {
                return null;
            }
            return new ArrayList<>(queue);
        }

        @Override
        public String persistSteerMessage(String sessionId, String messageId, String steerId,
                String content, Object mentionedItems, String channel) {
            persistCalls.add(sessionId + "|" + messageId + "|" + steerId + "|" + content + "|" + channel);
            mentionedItemsSeen.add(mentionedItems);
            if (sharedOrder != null) {
                sharedOrder.add("persist:" + steerId);
            }
            if (persistFailure != null) {
                throw persistFailure;
            }
            return persistResults.containsKey(steerId)
                    ? persistResults.get(steerId) : "user-row-" + steerId;
        }
    }

    static final class RecordingEventBus implements EventBusInterface {
        final List<Event> events = new ArrayList<>();
        final List<Object> sharedOrder;
        /** 事件发出时同步回调（快照消息/pending 可见性用）。 */
        final List<java.util.function.Consumer<Event>> listeners = new ArrayList<>();

        RecordingEventBus() {
            this(null);
        }

        RecordingEventBus(List<Object> sharedOrder) {
            this.sharedOrder = sharedOrder;
        }

        @Override public void on(String eventType, EventHandler handler) { }

        @Override public void emit(Event event) {
            events.add(event);
            if (sharedOrder != null) {
                sharedOrder.add("event");
            }
            for (java.util.function.Consumer<Event> listener : listeners) {
                listener.accept(event);
            }
        }
    }

    /** 消息追加记录（区分 messages.add 与 pending.add）。 */
    static final class RecordingMessages extends ArrayList<ChatMessage> {
        final List<Object> order;

        RecordingMessages(List<Object> order) {
            this.order = order;
        }

        @Override
        public boolean add(ChatMessage m) {
            if (order != null) {
                order.add("messages.add");
            }
            return super.add(m);
        }
    }

    /** pending 追加记录。 */
    static final class RecordingPending extends ArrayList<String> {
        final List<Object> order;

        RecordingPending(List<Object> order) {
            this.order = order;
        }

        @Override
        public boolean add(String s) {
            if (order != null) {
                order.add("pending.add");
            }
            return super.add(s);
        }
    }

    private static Map<String, Object> event(String id, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("content", content);
        return m;
    }

    private static Engine46bStubSupport.StubChat noopChat() {
        return new Engine46bStubSupport.StubChat(List.of());
    }

    private static AgentEngine engine(EventBusInterface bus) {
        AgentConfig cfg = new AgentConfig();
        cfg.setMaxIterations(10);
        cfg.setTemperature(0.7);
        return new AgentEngine(cfg, noopChat(), new ToolRegistry(), bus, null, null,
                SESSION, "CUSTOM_AGENT_TEMPLATE");
    }

    /** 事件快照（类型/会话/载荷四字段）。 */
    private record InjectedEvent(String type, String sessionId, UserMessageInjectedData data, String id) {}

    private static List<InjectedEvent> injectedEvents(RecordingEventBus bus) {
        List<InjectedEvent> out = new ArrayList<>();
        for (Event e : bus.events) {
            if (EventType.EVENT_USER_MESSAGE_INJECTED.equals(e.getType())) {
                out.add(new InjectedEvent(e.getType(), e.getSessionId(),
                        (UserMessageInjectedData) e.getData(), e.getId()));
            }
        }
        return out;
    }

    // ── 矩阵：null sink / poll 行为 ──────────────────────────

    @Test
    @DisplayName("null sink：返回 0；不 poll、不追加消息、不写 pending、不发事件")
    void nullSinkReturnsZeroWithoutSideEffects() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        List<ChatMessage> messages = new ArrayList<>(List.of(new ChatMessage("user", "q")));
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(messages);
        AgentState state = new AgentState();

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isZero();
        assertThat(messagesRef.items).hasSize(1);
        assertThat(state.getPendingSteerMessages()).isNull();
        assertThat(bus.events).as("无事件发出").isEmpty();
    }

    @Test
    @DisplayName("poll 参数：sessionId/messageId 原样传入，lastOffset 恒为 0（无引擎侧 offset）")
    void pollParamsPassedThroughWithZeroOffset() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);
        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(sink.pollCalls).containsExactly(SESSION + "|" + MESSAGE + "|0",
                SESSION + "|" + MESSAGE + "|0");
    }

    @Test
    @DisplayName("poll 抛 RuntimeException：不外抛，返回 0，无持久化/消息/pending/事件副作用")
    void pollFailureSwallowedReturnsZero() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.pollFailure = new RuntimeException("poll down");
        sink.queue = List.of(event("s-1", "内容"));
        engine.setSteerSink(sink);
        List<ChatMessage> messages = new ArrayList<>();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(messages);
        AgentState state = new AgentState();

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isZero();
        assertThat(sink.persistCalls).as("poll 失败后不触达持久化").isEmpty();
        assertThat(messages).isEmpty();
        assertThat(state.getPendingSteerMessages()).isNull();
        assertThat(bus.events).isEmpty();
    }

    @Test
    @DisplayName("poll 返回 null 或空列表：返回 0，无其他副作用")
    void pollNullOrEmptyReturnsZero() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink nullSink = new RecordingSteerSink();
        nullSink.returnNullFromPoll = true;
        RecordingSteerSink emptySink = new RecordingSteerSink();
        emptySink.queue = List.of();
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        assertThat(engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE)).isZero();
        engine.setSteerSink(nullSink);
        assertThat(engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE)).isZero();
        assertThat(messagesRef.items).isEmpty();
        assertThat(bus.events).isEmpty();
    }

    // ── 矩阵：净化与持久化参数 ────────────────────────────────

    @Test
    @DisplayName("内容净化：先 CRLF/CR→LF 再 trim；纯空白跳过；缺键/非字符串按空串处理")
    void sanitizeCrlfCrTrimAndSkipBlank() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        Map<String, Object> blank = event("s-blank", "  \r\n ");
        Map<String, Object> missingKey = new LinkedHashMap<>();
        missingKey.put("id", "s-missing");
        Map<String, Object> nonString = new LinkedHashMap<>();
        nonString.put("id", "s-nonstring");
        nonString.put("content", 42);
        sink.queue = List.of(
                event("s-1", "  \r\n  hello \r world \r\n "),
                blank, missingKey, nonString);
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isEqualTo(1);
        assertThat(sink.persistCalls).as("只有净化后非空的事件触达持久化").hasSize(1);
        assertThat(sink.persistCalls.get(0)).contains("hello \n world");
        assertThat(messagesRef.items).hasSize(1);
        assertThat(state.getPendingSteerMessages()).containsExactly("user-row-s-1");
    }

    @Test
    @DisplayName("持久化参数：净化后 content、steerId、同一 mentionedItems 引用与 channel；会话/消息 ID 不变")
    void persistParamsCarrySanitizedContentAndOpaqueMentions() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        List<Object> mentions = List.of(Map.of("id", "m-1"));
        Map<String, Object> evt = event("s-1", "需要  \r\n 追加");
        evt.put("mentionedItems", mentions);
        evt.put("channel", "im");
        sink.queue = List.of(evt);
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(sink.persistCalls).containsExactly(SESSION + "|" + MESSAGE + "|s-1|"
                + SteerIntake.sanitizeSteerContent("需要  \r\n 追加") + "|im");
        assertThat(sink.mentionedItemsSeen.get(0)).as("mentions 不透明透传（同一引用）").isSameAs(mentions);
    }

    @Test
    @DisplayName("持久化返回 null/空串：不追加消息、不写 pending、不发事件；继续处理后续事件")
    void persistReturnsBlankSkipsInjectionAndContinues() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.persistResults.put("s-1", "");
        sink.persistResults.put("s-2", null);
        sink.queue = List.of(event("s-1", "第一条"), event("s-2", "第二条"), event("s-3", "第三条"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).as("失败项不计入，成功项 s-3 注入").isEqualTo(1);
        assertThat(messagesRef.items).hasSize(1);
        assertThat(state.getPendingSteerMessages()).containsExactly("user-row-s-3");
        assertThat(injectedEvents(bus)).hasSize(1);
        assertThat(injectedEvents(bus).get(0).data().getSteerId()).isEqualTo("s-3");
    }

    @Test
    @DisplayName("多条部分失败：成功项继续注入并计入返回值；失败项不因追加/发事件伪装成功")
    void multiPartialFailureReturnsSuccessCount() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.persistResults.put("s-1", "user-row-s-1");
        sink.persistResults.put("s-2", "");
        sink.persistResults.put("s-3", "user-row-s-3");
        sink.queue = List.of(event("s-1", "一"), event("s-2", "二"), event("s-3", "三"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isEqualTo(2);
        assertThat(sink.persistCalls).as("失败项也触达过持久化").hasSize(3);
        assertThat(state.getPendingSteerMessages()).containsExactly("user-row-s-1", "user-row-s-3");
        assertThat(injectedEvents(bus)).hasSize(2);
        assertThat(messagesRef.items).extracting(ChatMessage::getContent)
                .as("失败项不进模型消息")
                .allSatisfy(content -> assertThat(content).doesNotContain("二"));
    }

    @Test
    @DisplayName("持久化抛 RuntimeException：保持向外传播（不与 poll 同款吞异常）")
    void persistFailurePropagates() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.persistFailure = new RuntimeException("persist down");
        sink.queue = List.of(event("s-1", "内容"));
        engine.setSteerSink(sink);
        List<ChatMessage> messages = new ArrayList<>();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(messages);
        AgentState state = new AgentState();

        assertThatThrownBy(() -> engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("persist down");
        assertThat(messages).as("持久化失败不追加消息").isEmpty();
        assertThat(state.getPendingSteerMessages()).isNull();
        assertThat(bus.events).isEmpty();
    }

    // ── 顺序与 pending 语义 ──────────────────────────────────

    @Test
    @DisplayName("成功副作用顺序：poll → persist → messages.add → pending.add → event")
    void successSideEffectOrder() {
        List<Object> order = new ArrayList<>();
        RecordingSteerSink sink = new RecordingSteerSink(order);
        sink.queue = List.of(event("s-1", "继续做这一步"));
        List<String> messagesAtEvent = new ArrayList<>();
        List<String> pendingAtEvent = new ArrayList<>();
        RecordingMessages messages = new RecordingMessages(order);
        RecordingPending pending = new RecordingPending(order);
        AgentState state = new AgentState();
        state.setPendingSteerMessages(pending);
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(messages);
        RecordingEventBus bus = new RecordingEventBus(order);
        bus.listeners.add(e -> {
            messages.stream().map(ChatMessage::getContent).forEach(messagesAtEvent::add);
            pendingAtEvent.addAll(pending);
        });
        AgentEngine engine = engine(bus);
        engine.setSteerSink(sink);

        int injected = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isEqualTo(1);
        assertThat(order).as("poll → persist → messages.add → pending.add → event").containsExactly(
                "poll", "persist:s-1", "messages.add", "pending.add", "event");
        assertThat(messagesAtEvent).as("事件发出时模型消息已可见").hasSize(1);
        assertThat(pendingAtEvent).as("事件发出时 pending ID 已可见").containsExactly("user-row-s-1");
    }

    @Test
    @DisplayName("pending 已有值：原列表后追加，不清空此前 ID")
    void pendingAppendsWithoutClearingExisting() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.queue = List.of(event("s-1", "一"), event("s-2", "二"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        state.setPendingSteerMessages(new ArrayList<>(List.of("existing-1")));
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(state.getPendingSteerMessages()).containsExactly(
                "existing-1", "user-row-s-1", "user-row-s-2");
    }

    @Test
    @DisplayName("pending 为 null：初始化后写入本次注入的行 ID")
    void nullPendingInitializedWithInjectedIds() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.queue = List.of(event("s-1", "一"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(state.getPendingSteerMessages()).containsExactly("user-row-s-1");
    }

    // ── 事件载荷与包装文本 ────────────────────────────────────

    @Test
    @DisplayName("注入事件：类型、sessionId 与 UserMessageInjectedData 四字段一致")
    void injectedEventPayloadFields() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.queue = List.of(event("s-1", "追加说明 \r\n 第二行"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        List<InjectedEvent> events = injectedEvents(bus);
        assertThat(events).hasSize(1);
        InjectedEvent injected = events.get(0);
        assertThat(injected.type()).isEqualTo(EventType.EVENT_USER_MESSAGE_INJECTED);
        assertThat(injected.sessionId()).isEqualTo(SESSION);
        assertThat(injected.id()).as("事件 ID 已生成").isNotEmpty();
        assertThat(injected.data().getSteerId()).isEqualTo("s-1");
        assertThat(injected.data().getContent()).isEqualTo("追加说明 \n 第二行");
        assertThat(injected.data().getMessageId()).isEqualTo(MESSAGE);
        assertThat(injected.data().getUserMessageId()).isEqualTo("user-row-s-1");
    }

    @Test
    @DisplayName("包装文本逐字：模型消息为 user 角色 + 完整 steerMessage/continueTask 包裹；持久化与事件用净化原文")
    void wrappedModelMessageIsVerbatim() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.queue = List.of(event("s-1", "继续做这一步"));
        engine.setSteerSink(sink);
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(messagesRef.items).hasSize(1);
        ChatMessage message = messagesRef.items.get(0);
        assertThat(message.getRole()).isEqualTo("user");
        assertThat(message.getContent()).isEqualTo("""
                <steerMessage>
                继续做这一步
                </steerMessage>
                <continueTask>
                This is guidance for the task in progress. Apply it and continue unfinished work unless the user explicitly changes or cancels the task.
                </continueTask>""");
        assertThat(sink.persistCalls.get(0)).as("持久化用净化原文，不带包装")
                .contains("|继续做这一步|");
        assertThat(injectedEvents(bus).get(0).data().getContent()).as("事件载荷用净化原文")
                .isEqualTo("继续做这一步");
    }

    // ── 晚绑定与二次 drain ────────────────────────────────────

    @Test
    @DisplayName("sink 晚绑定：A → B → null；每次 drain 使用当时 sink，不固化构造时状态")
    void sinkLateBindingFollowsCurrentSetter() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        RecordingSteerSink sinkA = new RecordingSteerSink();
        sinkA.queue = List.of(event("a-1", "A 的内容"));
        RecordingSteerSink sinkB = new RecordingSteerSink();
        sinkB.queue = List.of(event("b-1", "B 的内容"));
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        engine.setSteerSink(sinkA);
        assertThat(engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE)).isEqualTo(1);
        assertThat(sinkA.pollCalls).hasSize(1);

        engine.setSteerSink(sinkB);
        assertThat(engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE)).isEqualTo(1);
        assertThat(sinkA.pollCalls).as("A 不再被 poll").hasSize(1);
        assertThat(sinkB.pollCalls).hasSize(1);

        engine.setSteerSink(null);
        assertThat(engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE)).isZero();
        assertThat(sinkB.pollCalls).as("null sink 不再 poll").hasSize(1);
    }

    @Test
    @DisplayName("窄装配：new SteerIntake(eventBus) 脱离引擎直接 drain 成功注入并发事件")
    void narrowAssemblyWithoutFullEngine() {
        RecordingEventBus bus = new RecordingEventBus();
        SteerIntake intake = new SteerIntake(bus);
        RecordingSteerSink sink = new RecordingSteerSink();
        sink.queue = List.of(event("s-1", "窄装配注入"));
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        int injected = intake.drainSteerMessages(sink, state, messagesRef, SESSION, MESSAGE);

        assertThat(injected).isEqualTo(1);
        assertThat(messagesRef.items).hasSize(1);
        assertThat(messagesRef.items.get(0).getRole()).isEqualTo("user");
        assertThat(state.getPendingSteerMessages()).containsExactly("user-row-s-1");
        List<InjectedEvent> events = injectedEvents(bus);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).data().getUserMessageId()).isEqualTo("user-row-s-1");
        // null sink 同样安全（不 poll 不发事件）
        assertThat(intake.drainSteerMessages(null, state, messagesRef, SESSION, MESSAGE)).isZero();
    }

    @Test
    @DisplayName("第二次 drain：由 sink 消费标记决定（FakeSteerSink consumed）；引擎不新增 offset")
    void secondDrainDrivenBySinkConsumptionMarking() {
        RecordingEventBus bus = new RecordingEventBus();
        AgentEngine engine = engine(bus);
        engine.setSteerSink(new Engine46bStubSupport.FakeSteerSink(
                Engine46bStubSupport.steerEntry("steer-1", "第一轮注入")));
        AgentState state = new AgentState();
        AgentEngine.MsgRef messagesRef = new AgentEngine.MsgRef(new ArrayList<>());

        int first = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);
        int second = engine.drainSteerMessages(state, messagesRef, SESSION, MESSAGE);

        assertThat(first).isEqualTo(1);
        assertThat(second).as("队列消费完：二次 drain 零注入").isZero();
        assertThat(state.getPendingSteerMessages()).hasSize(1);
    }
}
