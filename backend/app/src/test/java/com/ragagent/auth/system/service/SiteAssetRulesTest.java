package com.ragagent.auth.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.SystemCode;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** 站点品牌图片的取值口径：空串清除、白名单格式、128KB 上限。 */
class SiteAssetRulesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void emptyStringClearsTheAsset() {
        assertThatCode(() -> SiteAssetRules.validate("site.logo", MAPPER.readTree("\"\"")))
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsSupportedImageDataUri() throws Exception {
        String png = dataUri("image/png", 1024);
        assertThatCode(() -> SiteAssetRules.validate("site.logo", MAPPER.readTree(quote(png))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsNonImageDataUri() throws Exception {
        String html = dataUri("text/html", 32);
        assertRejectedWith("site.icon", html, "expected image data URI");
    }

    @Test
    void rejectsPayloadOverTheLimit() throws Exception {
        String oversize = dataUri("image/png", 128 * 1024 + 1);
        assertRejectedWith("site.logo", oversize, "exceeds 128KB");
    }

    @Test
    void rejectsNonTextualValue() throws Exception {
        assertRejectedWith("site.logo", 1, "expected string");
    }

    private static String dataUri(String mime, int bytes) {
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(new byte[bytes]);
    }

    private static String quote(String value) throws Exception {
        return MAPPER.writeValueAsString(value);
    }

    private static void assertRejectedWith(String key, Object rawValue, String reasonPart)
            throws Exception {
        String json = rawValue instanceof String text ? quote(text) : String.valueOf(rawValue);
        assertThatThrownBy(() -> SiteAssetRules.validate(key, MAPPER.readTree(json)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> {
                    AppError appError = ((BizException) error).appError();
                    assertThat(appError.code()).isEqualTo(SystemCode.SETTING_VALUE_INVALID.code());
                    assertThat(appError.messageArgs())
                            .anyMatch(arg -> String.valueOf(arg).contains(reasonPart));
                });
    }
}
