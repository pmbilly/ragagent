package com.ragagent.agentmanagement.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ragagent.agentmanagement.api.AgentManagementCode;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.initialization.api.InitializationCode;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * agentmanagement / initialization 域业务码的七语种渲染与旧对外码对账。
 */
class AgentManagementErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(AgentManagementCode.class, AgentManagementCode.values());
        ErrorResponseCodeMapper.registerAll(AgentManagementCode.values(),
                c -> ((AgentManagementCode) c).legacyResponseCode());
        CodeCache.register(InitializationCode.class, InitializationCode.values());
        ErrorResponseCodeMapper.registerAll(InitializationCode.values(),
                c -> ((InitializationCode) c).legacyResponseCode());
    }

    private static String render(DomainCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void agentNotFoundRendersSevenLocalesAndKeepsLegacyCode() {
        assertEquals("Agent not found", render(AgentManagementCode.AGENT_NOT_FOUND, "en-US"));
        assertEquals("智能体不存在", render(AgentManagementCode.AGENT_NOT_FOUND, "zh-CN"));
        assertEquals("智能體不存在", render(AgentManagementCode.AGENT_NOT_FOUND, "zh-HK"));
        assertEquals("agente no encontrado", render(AgentManagementCode.AGENT_NOT_FOUND, "es-ES"));
        assertEquals("agente não encontrado", render(AgentManagementCode.AGENT_NOT_FOUND, "pt-BR"));
        assertEquals("агент не найден", render(AgentManagementCode.AGENT_NOT_FOUND, "ru-RU"));
        assertEquals("ไม่พบเอเจนต์", render(AgentManagementCode.AGENT_NOT_FOUND, "th-TH"));
        assertEquals(1003, AgentManagementCode.AGENT_NOT_FOUND.legacyResponseCode());
    }

    @Test
    void suggestionTemplatesKeepGoldenBytes() {
        // 金片 ag-create-bad-starter-mode / ag-create-empty-starter-item
        assertEquals("invalid starter suggestion mode \"bogus\"",
                render(AgentManagementCode.SUGGESTION_STARTERS_MODE, "en-US", "\"bogus\""));
        assertEquals("starter suggestion 2 cannot be empty",
                render(AgentManagementCode.SUGGESTION_STARTER_EMPTY, "en-US", "2"));
        assertEquals("starter suggestion count must be between 1 and 8",
                render(AgentManagementCode.SUGGESTION_STARTERS_COUNT, "en-US"));
    }

    @Test
    void skillReferenceTemplatesUseCount() {
        assertEquals("skill is referenced by 3 agent(s); rename would make them lose the skill",
                render(AgentManagementCode.SKILL_RENAME_REFERENCED, "en-US", "3"));
        assertEquals("file not found in skill: SKILL.md",
                render(AgentManagementCode.SKILL_FILE_NOT_FOUND, "en-US", "SKILL.md"));
    }

    @Test
    void initializationCodesKeepLegacyFamilies() {
        assertEquals(1000, InitializationCode.KB_HAS_FILES.legacyResponseCode());
        assertEquals(1003, InitializationCode.KB_NOT_FOUND.legacyResponseCode());
        assertEquals("Base URL failed the security check: SSRF validation failed: blocked. "
                        + "If this address is trusted, contact operations to add the host to "
                        + "SSRF_WHITELIST_EXTRA on the server (exact domain / *.example.com wildcard / "
                        + "IP / CIDR). Example: SSRF_WHITELIST_EXTRA=10.0.0.1,*.example.com,10.0.0.0/8",
                render(InitializationCode.SSRF_BLOCKED, "en-US", "Base URL",
                        "SSRF validation failed: blocked", "10.0.0.1"));
    }
}
