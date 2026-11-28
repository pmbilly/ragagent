package com.ragagent.memory.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ragagent.audit.api.AuditCode;
import com.ragagent.config.api.ConfigCode;
import com.ragagent.favorite.api.FavoriteCode;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.memory.api.MemoryCode;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * memory / favorite / audit / config 域业务码的七语种渲染与旧对外码对账。
 */
class MemoryErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        register(MemoryCode.class, MemoryCode.values());
        register(FavoriteCode.class, FavoriteCode.values());
        register(AuditCode.class, AuditCode.values());
        register(ConfigCode.class, ConfigCode.values());
    }

    private static void register(Class<?> owner, DomainCode[] codes) {
        CodeCache.register(owner, codes);
    }

    private static String render(DomainCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void memoryNotFoundRendersSevenLocales() {
        assertEquals("memory not found", render(MemoryCode.NOT_FOUND, "en-US"));
        assertEquals("记忆不存在", render(MemoryCode.NOT_FOUND, "zh-CN"));
        assertEquals("記憶不存在", render(MemoryCode.NOT_FOUND, "zh-HK"));
        assertEquals("memoria no encontrada", render(MemoryCode.NOT_FOUND, "es-ES"));
        assertEquals("memória não encontrada", render(MemoryCode.NOT_FOUND, "pt-BR"));
        assertEquals("память не найдена", render(MemoryCode.NOT_FOUND, "ru-RU"));
        assertEquals("ไม่พบความจำ", render(MemoryCode.NOT_FOUND, "th-TH"));
    }

    @Test
    void memoryFallbacksKeepLegacy500() {
        assertEquals("Failed to list memories", render(MemoryCode.LIST_FAILED, "en-US"));
    }

    @Test
    void smallDomainsKeepLegacyFamilies() {
        assertEquals("invalid favorite resource type",
                render(FavoriteCode.INVALID_RESOURCE_TYPE, "en-US"));
        assertEquals("workspace id must be a positive integer",
                render(AuditCode.WORKSPACE_ID_INVALID, "en-US"));
        assertEquals("Access denied: URL workspace does not match the active workspace",
                render(ConfigCode.WORKSPACE_MISMATCH, "en-US"));
    }
}
