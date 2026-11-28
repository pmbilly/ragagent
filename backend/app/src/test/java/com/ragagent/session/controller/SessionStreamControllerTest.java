package com.ragagent.session.controller;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.service.TenantService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.llm.api.ResponseType;
import com.ragagent.modelruntime.stream.StreamBatch;
import com.ragagent.modelruntime.stream.StreamEvent;
import com.ragagent.modelruntime.stream.StreamManager;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.service.sse.JsonSseFrameSink;
import com.ragagent.session.service.sse.StreamEventEmitter;
import com.ragagent.session.support.MessageNotFoundException;
import com.ragagent.session.support.SessionNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * {@code continue-stream} 端点的行为契约。
 *
 * <p>重点是<b>错误映射</b>与<b>帧序列</b>：这条路径上有四种互不相同的失败
 * （两种 404 文案不同、一种 400、一种 403），还有"已经完成就只回放不进轮询"这条分支。
 * 这些都不是能从直觉推出来的。</p>
 */
class SessionStreamControllerTest {

    @org.junit.jupiter.api.BeforeAll
    static void installRenderer() {
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.session.api.SessionCode.class,
                com.ragagent.session.api.SessionCode.values());
        com.ragagent.framework.error.ErrorResponseCodeMapper.registerAll(
                com.ragagent.session.api.SessionCode.values(),
                c -> ((com.ragagent.session.api.SessionCode) c).legacyResponseCode());
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.framework.error.FrameworkCode.class,
                com.ragagent.framework.error.FrameworkCode.values());
        com.ragagent.framework.web.error.StaticErrorRenderer.install(
                com.ragagent.fixtures.ErrorHandlerTestFixtures.renderer(),
                new com.ragagent.framework.web.error.ErrorLocaleResolver());
    }

    private static final String SESSION_ID = "sess-1";
    private static final String MESSAGE_ID = "msg-1";
    private static final String REQUEST_ID = "req-1";

    private SessionService sessionService;
    private MessageService messageService;
    private StreamManager streamManager;
    private StreamEventEmitter emitter;
    private SessionStreamController controller;

    /** 控制器测试用的普通 mapper（帧字节形态由 {@code JsonSseFrameSinkTest} 覆盖）。 */
    private static ObjectMapper streamMapper() {
        // 契约载荷（ResponseType 等）的线格式由 mixin 模块承载（B268-A②）
        return JsonMappers.lenient();
    }

    @BeforeEach
    void setUp() {
        sessionService = mock(SessionService.class);
        messageService = mock(MessageService.class);
        streamManager = mock(StreamManager.class);
        emitter = new StreamEventEmitter(new JsonSseFrameSink(streamMapper()));
        controller = new SessionStreamController(
                sessionService, messageService, streamManager, emitter, absent(), absent(),
                // 租户服务桩：上下文里有 tenantId 但库里没有该租户 → 解析器按"无租户"降级
                // （与 A3-3 接线前传 null 的可见行为一致）
                new TenantService(null, null, null) {
                    @Override
                    public TenantRowView getTenantById(long id) {
                        return null;
                    }
                },
                // 解析器工厂桩：本测试不覆盖 resource_urls 重写路径
                (tenant, svc, resolver) -> null);
        TenantContext.set(10002L, null, "viewer", false, "u-1", false);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        APIKeyScopeContext.clear();
    }

    /** 端口目前没有生产实现——测试里就照实传"没有这个 bean"。 */
    private static <T> ObjectProvider<T> absent() {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                throw new NoSuchBeanDefinitionException("absent");
            }

            @Override
            public T getObject(Object... args) {
                throw new NoSuchBeanDefinitionException("absent");
            }

            @Override
            public T getIfAvailable() {
                return null;
            }

            @Override
            public T getIfUnique() {
                return null;
            }
        };
    }

    private static StreamEvent event(String id, ResponseType type, String content, boolean done) {
        StreamEvent evt = new StreamEvent(id, type, content, done);
        evt.setTimestamp(java.time.OffsetDateTime.now());
        return evt;
    }

    private void givenSession() {
        when(sessionService.getSession(anyString())).thenReturn(new Session());
    }

    private void givenMessage(String requestId) {
        Message message = new Message();
        message.setId(MESSAGE_ID);
        message.setRequestId(requestId);
        when(messageService.getMessage(anyString(), anyString())).thenReturn(message);
    }

    private String invoke(String messageId, String resourceUrls, MockHttpServletResponse response)
            throws Exception {
        // 异步化后帧由虚拟线程经 SseEmitter 写出——直调控制器不再触达响应，
        // 改走 MockMvc 异步管线（asyncStarted → 等待虚拟线程收束 → asyncDispatch 落响应体）
        var builder = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/sessions/continue-stream/" + SESSION_ID);
        if (messageId != null) {
            builder.param("messageId", messageId);
        }
        if (resourceUrls != null) {
            builder.param("resource_urls", resourceUrls);
        }
        org.springframework.test.web.servlet.MvcResult result = mockMvc().perform(builder).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result.getAsyncResult();
            result = mockMvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .asyncDispatch(result)).andReturn();
        }
        if (response != null) {
            response.setStatus(result.getResponse().getStatus());
            for (String h : result.getResponse().getHeaderNames()) {
                response.setHeader(h, result.getResponse().getHeader(h));
            }
        }
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }


    /** 直调控制器（不走异步管线）：入参/前置校验仍在请求线程同步抛 BizException。 */
    private void invokeDirect(String messageId, String resourceUrls) {
        try {
            controller.continueStream(SESSION_ID, messageId, resourceUrls,
                    new org.springframework.mock.web.MockHttpServletRequest(),
                    new MockHttpServletResponse());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private org.springframework.test.web.servlet.MockMvc mockMvc() {
        return org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
    }

    // ── 入参校验（都在写任何 SSE 头之前） ────────────────────────────────────

    @Test
    void missingMessageIdIs400() {
        assertThatThrownBy(() -> invokeDirect(null, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(SessionCode.STREAM_MESSAGE_ID_REQUIRED.code()));
    }

    /** 非法的 {@code resource_urls} 必须是普通 400——这正是"必须在 SSE 头之前解析"的理由。 */
    @Test
    void invalidResourceUrlsIs400() {
        assertThatThrownBy(() -> invokeDirect(MESSAGE_ID, "yes-please"))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().businessCode())
                            .isEqualTo(SessionCode.RESOURCE_MODE_INVALID.code());
                    assertThat(e.appError().code()).isEqualTo(1001018093);
                });
    }

    /** 受知识库限制的 Key 求 public → **403**（不是 400）：请求合法，是授权范围不允许。 */
    @Test
    void publicForKbRestrictedKeyIs403() {
        APIKeyScopeContext.set(new TenantAPIKeyScope(1L, "tenant", false, List.of("kb-1"), null));

        assertThatThrownBy(() -> invokeDirect(MESSAGE_ID, "public"))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(SessionCode.RESOURCE_MODE_FORBIDDEN.code()));
    }

    // ── 两种 404 文案不同，别统一 ───────────────────────────────────────────

    @Test
    void sessionNotFoundIs404WithItsOwnMessage() {
        when(sessionService.getSession(anyString())).thenThrow(new SessionNotFoundException());

        assertThatThrownBy(() -> invokeDirect(MESSAGE_ID, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(SessionCode.SESSION_NOT_FOUND.code()));
    }

    /**
     * 消息不存在时的文案是 {@code "record not found"}，
     * **不是** {@code "message not found"}。
     */
    @Test
    void messageNotFoundIs404WithGormWording() {
        givenSession();
        when(messageService.getMessage(anyString(), anyString()))
                .thenThrow(new MessageNotFoundException());

        assertThatThrownBy(() -> invokeDirect(MESSAGE_ID, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(SessionCode.RECORD_NOT_FOUND.code()));
    }

    /** {@code getMessage} 里那层会话可见性判定失败 → 404 用的是**会话**的文案。 */
    @Test
    void sessionNotVisibleFromMessageServiceIs404() {
        givenSession();
        when(messageService.getMessage(anyString(), anyString()))
                .thenThrow(new SessionNotFoundException());

        assertThatThrownBy(() -> invokeDirect(MESSAGE_ID, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.appError().businessCode())
                        .isEqualTo(SessionCode.SESSION_NOT_FOUND.code()));
    }

    // ── 事件为空 → 手写信封（对象键**按字母序**） ───────────────────

    @Test
    void emptyStreamIs404WithHandWrittenEnvelope() throws Exception {
        givenSession();
        givenMessage(REQUEST_ID);
        when(streamManager.getEvents(anyString(), anyString(), anyInt()))
                .thenReturn(StreamBatch.empty(0));

        MockHttpServletResponse response = new MockHttpServletResponse();
        String body = invoke(MESSAGE_ID, null, response);

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(body).isEqualTo("{\"error\":\"No stream events found\"}");
    }

    // ── 回放 ────────────────────────────────────────────────────────────────

    /** 已经完成的流：回放全部事件后**直接返回**，不进轮询。 */
    @Test
    void completedStreamReplaysAndReturnsWithoutPolling() throws Exception {
        givenSession();
        givenMessage(REQUEST_ID);
        List<StreamEvent> events = List.of(
                event("e1", ResponseType.AGENT_QUERY, "", true),
                event("e2", ResponseType.ANSWER, "hi", false),
                event("e3", ResponseType.COMPLETE, "", true));
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(new StreamBatch(events, 3));

        MockHttpServletResponse response = new MockHttpServletResponse();
        String body = invoke(MESSAGE_ID, null, response);

                // F8 钉：SseEmitter 化后的线上值（旧实现的 charset 后缀已消失——spec 合法，SseContract 契约表本就无 charset）
        assertThat(response.getHeader("Content-Type")).isEqualTo("text/event-stream");
        assertThat(response.getHeader("X-Accel-Buffering")).isEqualTo("no");
        assertThat(body).contains("\"responseType\":\"agentQuery\"");
        assertThat(body).contains("\"responseType\":\"answer\"");
        assertThat(body).contains("\"responseType\":\"complete\"");
        // 回放顺序 = 存储顺序
        assertThat(body.indexOf("agentQuery")).isLessThan(body.indexOf("\"answer\""));
        assertThat(body.indexOf("\"answer\"")).isLessThan(body.indexOf("\"complete\""));
    }

    /** 未完成的流：轮询到 {@code complete} 就收尾，帧按到达顺序追加。 */
    @Test
    void liveStreamPollsUntilComplete() throws Exception {
        givenSession();
        givenMessage(REQUEST_ID);
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(new StreamBatch(new ArrayList<>(
                        List.of(event("e1", ResponseType.ANSWER, "part1", false))), 1));
        when(streamManager.getEvents(anyString(), anyString(), eq(1)))
                .thenReturn(new StreamBatch(new ArrayList<>(List.of(
                        event("e2", ResponseType.ANSWER, "part2", false),
                        event("e3", ResponseType.COMPLETE, "", true))), 3));

        MockHttpServletResponse response = new MockHttpServletResponse();
        String body = invoke(MESSAGE_ID, null, response);

        assertThat(body).contains("part1").contains("part2").contains("\"complete\"");
        assertThat(body.indexOf("part1")).isLessThan(body.indexOf("part2"));
    }

    /**
     * 未完成的流中途收到 {@code error}+done：错误帧写出后**立即收尾**，不再读后续 offset。
     * 修复前会当作普通事件继续轮询，直到客户端断开——HTTP 线程被永久占用。
     */
    @Test
    void liveStreamStopsOnErrorDone() throws Exception {
        givenSession();
        givenMessage(REQUEST_ID);
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(new StreamBatch(new ArrayList<>(
                        List.of(event("e1", ResponseType.ANSWER, "part1", false))), 1));
        when(streamManager.getEvents(anyString(), anyString(), eq(1)))
                .thenReturn(new StreamBatch(new ArrayList<>(
                        List.of(event("e2", ResponseType.ERROR, "boom", true))), 2));
        // 修复前会继续读 offset=2（拿到 complete 才收尾）；修复后不应触碰
        when(streamManager.getEvents(anyString(), anyString(), eq(2)))
                .thenReturn(new StreamBatch(new ArrayList<>(
                        List.of(event("e3", ResponseType.COMPLETE, "", true))), 3));

        MockHttpServletResponse response = new MockHttpServletResponse();
        String body = invoke(MESSAGE_ID, null, response);

        assertThat(body).contains("boom");
        verify(streamManager, never()).getEvents(anyString(), anyString(), eq(2));
    }

    // ── 辅助函数 ────────────────────────────────────────────────────────────

    /** {@code sanitize}：换行/制表归一成空格，其余控制字符丢弃。 */
    @Test
    void sanitizeMatchesGo() {
        assertThat(LogSanitizer.sanitize("a\nb")).isEqualTo("a b");
        assertThat(LogSanitizer.sanitize("a\r\nb")).isEqualTo("a  b");
        assertThat(LogSanitizer.sanitize("a\tb")).isEqualTo("a b");
        assertThat(LogSanitizer.sanitize("ab")).isEqualTo("ab");
        assertThat(LogSanitizer.sanitize("正常 id")).isEqualTo("正常 id");
        assertThat(LogSanitizer.sanitize(null)).isEmpty();
        assertThat(LogSanitizer.sanitize("")).isEmpty();
    }

    /** 手写信封的字节：对象体键按字母序，所以 {@code error} 在前。 */
    @Test
    void handWrittenEnvelopeIsKeySorted() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        SessionStreamController.writeJsonError(new org.springframework.mock.web.MockHttpServletRequest(),
                response, 404, com.ragagent.session.api.SessionCode.INCOMPLETE_MESSAGE_NOT_FOUND);

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentType()).isEqualTo("application/json; charset=utf-8");
        assertThat(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8))
                .isEqualTo("{\"error\":\"Incomplete message not found\"}");
    }
}
