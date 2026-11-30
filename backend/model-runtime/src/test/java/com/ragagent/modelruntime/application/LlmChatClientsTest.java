package com.ragagent.modelruntime.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.http.LlmTransport;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.modelruntime.adapter.provider.chat.RemoteApiChat;
import com.ragagent.modelruntime.adapter.provider.chat.anthropic.AnthropicChat;
import com.ragagent.modelruntime.api.ChatConfig;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 聊天实例工厂（{@code LlmChatClients#create} / {@code newRemoteChat}）的分发契约。
 *
 * 构造期会做 SSRF 校验，而本机 DNS 可能把公网域名解析到受限段
 * （实测 api.openai.com → Teredo 地址），故先把测试用域名加入白名单，
 * 让断言聚焦在**类型分发**而非网络环境。
 */
class LlmChatClientsTest {

    private static SsrfGuard previous;
    /** 进入本类时的进程级白名单（SsrfGuard 是 static，改后必须按快照还原）。 */
    private static SsrfGuard.Whitelist whitelistSnapshot;

    @BeforeAll
    static void allowTestHosts() {
        whitelistSnapshot = SsrfGuard.snapshotWhitelist();
        previous = new SsrfGuard();
        SsrfGuard guard = new SsrfGuard();
        guard.reloadWhitelist("api.openai.com,api.deepseek.com,api.anthropic.com");
        LlmTransport.setSsrfGuard(guard);
    }

    @AfterAll
    static void restoreGuard() {
        LlmTransport.setSsrfGuard(previous);
        SsrfGuard.restoreWhitelist(whitelistSnapshot);
    }

    private static ChatConfig remote(String baseUrl, String provider) {
        ChatConfig c = new ChatConfig();
        c.setSource("remote");
        c.setBaseUrl(baseUrl);
        c.setModelName("test-model");
        c.setModelId("m1");
        c.setApiKey("sk-test");
        c.setProvider(provider);
        return c;
    }

    /** Anthropic provider → 走独立的 Messages 协议实现（而不是 OpenAI 兼容路径）。 */
    @Test
    void remoteChatWithAnthropicProviderUsesAnthropicClient() {
        LlmChatClient c = LlmChatClients.newRemoteChat(remote("https://api.anthropic.com/v1", "anthropic"));
        assertInstanceOf(AnthropicChat.class, c);
    }

    /** provider 为空时从 baseURL 探测（anthropic.com 子串）。 */
    @Test
    void remoteChatDetectsAnthropicFromBaseUrl() {
        LlmChatClient c = LlmChatClients.newRemoteChat(remote("https://api.anthropic.com/v1", ""));
        assertInstanceOf(AnthropicChat.class, c);
    }

    /** 其余 OpenAI 兼容厂商统一走 RemoteApiChat。 */
    @Test
    void remoteChatWithOtherProvidersUsesRemoteApiClient() {
        assertInstanceOf(RemoteApiChat.class,
                LlmChatClients.newRemoteChat(remote("https://api.deepseek.com/v1", "deepseek")));
        assertInstanceOf(RemoteApiChat.class,
                LlmChatClients.newRemoteChat(remote("https://api.openai.com/v1", "openai")));
    }

    /** 未知 source 报业务码（上游来源仅作参数）。 */
    @Test
    void unsupportedSourceThrows() {
        ChatConfig c = new ChatConfig();
        c.setSource("aliyun");
        BizException e = assertThrows(BizException.class,
                () -> LlmChatClients.create(c, null, null));
        assertEquals(ModelRuntimeCode.CHAT_SOURCE_UNSUPPORTED.code(), e.appError().businessCode());
        assertEquals("aliyun", String.valueOf(e.appError().messageArgs().get(0)));
    }
}
