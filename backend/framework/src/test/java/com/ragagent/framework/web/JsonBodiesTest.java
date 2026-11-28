package com.ragagent.framework.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import org.junit.jupiter.api.Test;

/** bindObject 的请求体形态 400 业务码钉子（文案由边界按语言渲染）。 */
class JsonBodiesTest {

    @Test
    void nonObjectBodyYieldsJsonTypeName() {
        assertThatThrownBy(() -> JsonBodies.bindObject("[\"a\"]"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(FrameworkCode.JSON_EXPECTED_OBJECT.code());
        assertThatThrownBy(() -> JsonBodies.bindObject("true"))
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(FrameworkCode.JSON_EXPECTED_OBJECT.code());
        assertThatThrownBy(() -> JsonBodies.bindObject(""))
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(FrameworkCode.JSON_EMPTY_BODY.code());
        assertThatThrownBy(() -> JsonBodies.bindObject("{not-json"))
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(FrameworkCode.REQUEST_BODY_MALFORMED.code());
        assertThatThrownBy(() -> JsonBodies.bindObject("[\"a\"]"))
                .isInstanceOf(BizException.class)
                .extracting(Throwable::getMessage)
                .asString()
                .startsWith("error code: " + FrameworkCode.JSON_EXPECTED_OBJECT.code() + ", error message: ");
    }
}
