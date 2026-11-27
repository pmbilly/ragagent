package com.ragagent.channel.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ragagent.channel.api.ChannelCode;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * channel 域业务码的七语种渲染与旧对外码对账。
 */
class ChannelErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(ChannelCode.class, ChannelCode.values());
        ErrorResponseCodeMapper.registerAll(ChannelCode.values(),
                c -> ((ChannelCode) c).legacyResponseCode());
    }

    private static String render(DomainCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void channelNotFoundRendersSevenLocalesAndKeepsLegacyCode() {
        assertEquals("embed channel not found", render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "en-US"));
        assertEquals("embed 渠道不存在", render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "zh-CN"));
        assertEquals("embed 渠道不存在", render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "zh-HK"));
        assertEquals("canal embed no encontrado",
                render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "es-ES"));
        assertEquals("canal embed não encontrado",
                render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "pt-BR"));
        assertEquals("embed-канал не найден",
                render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "ru-RU"));
        assertEquals("ไม่พบช่องทาง embed", render(ChannelCode.EMBED_CHANNEL_NOT_FOUND, "th-TH"));
        assertEquals(1003, ChannelCode.EMBED_CHANNEL_NOT_FOUND.legacyResponseCode());
    }

    @Test
    void duplicateBotTemplateKeepsGoldenBytes() {
        // ImContractTest 的 409 文案：渠道名带引号，id 原样
        assertEquals("this bot is already bound to channel \"ops\" (ch-9); "
                        + "each bot can only be connected to one channel",
                render(ChannelCode.DUPLICATE_BOT, "en-US", "\"ops\"", "ch-9"));
        assertEquals(1005, ChannelCode.DUPLICATE_BOT.legacyResponseCode());
    }

    @Test
    void platformValidationKeepsSingleQuotes() {
        assertEquals("field 'platform' is required",
                render(ChannelCode.PLATFORM_REQUIRED, "en-US"));
        assertEquals("platform must be one of: 'dingtalk', 'feishu', 'lark', 'mattermost', "
                        + "'qqbot', 'slack', 'telegram', 'wechat', 'wecom', 'yunzhijia'",
                render(ChannelCode.INVALID_PLATFORM, "en-US"));
    }

    @Test
    void ticketRejectionsSplitFromSessionGate() {
        assertEquals("customer token required",
                render(ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED, "en-US"));
        assertEquals("customer token required", render(ChannelCode.CUSTOMER_TOKEN_REQUIRED, "en-US"));
        assertEquals(1002, ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED.legacyResponseCode());
        assertEquals(1001, ChannelCode.CUSTOMER_TOKEN_REQUIRED.legacyResponseCode());
    }
}
