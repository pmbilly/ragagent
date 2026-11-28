package com.ragagent.datasource.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ragagent.datasource.api.DataSourceCode;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * datasource 域业务码的七语种渲染与旧对外码对账。
 */
class DataSourceErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(DataSourceCode.class, DataSourceCode.values());
    }

    private static String render(DomainCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void notFoundRendersSevenLocalesAndKeepsLegacyCode() {
        assertEquals("data source not found", render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "en-US"));
        assertEquals("数据源不存在", render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "zh-CN"));
        assertEquals("數據源不存在", render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "zh-HK"));
        assertEquals("fuente de datos no encontrada",
                render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "es-ES"));
        assertEquals("fonte de dados não encontrada",
                render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "pt-BR"));
        assertEquals("источник данных не найден",
                render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "ru-RU"));
        assertEquals("ไม่พบแหล่งข้อมูล", render(DataSourceCode.DATA_SOURCE_NOT_FOUND, "th-TH"));
    }

    @Test
    void connectorTemplatesKeepGoldenBytes() {
        // 金片 ds-create-bad-connector / ds-create-bad-creds 的英文逐字节保持
        assertEquals("connector type not found in registry",
                render(DataSourceCode.CONNECTOR_TYPE_NOT_FOUND, "en-US"));
        assertEquals("invalid configuration: config is nil",
                render(DataSourceCode.CONNECTOR_CONFIG_INVALID, "en-US", "config is nil"));
        assertEquals("invalid configuration",
                render(DataSourceCode.CONNECTOR_CONFIG_INVALID_BARE, "en-US"));
    }

    @Test
    void numericLimitIsNotGrouped() {
        assertEquals("limit must be between 1 and 100",
                render(DataSourceCode.LIST_LIMIT_RANGE, "en-US", "100"));
        assertEquals("limit 必须在 1 到 100 之间",
                render(DataSourceCode.LIST_LIMIT_RANGE, "zh-CN", "100"));
    }

}
