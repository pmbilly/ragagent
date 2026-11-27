package com.ragagent.knowledge.wiki.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.knowledge.wiki.api.WikiCode;
import org.junit.jupiter.api.Test;

/** 请求体绑定的 400 文案钉子（非对象 body / EOF）。 */
class WikiRequestBinderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void nonObjectBodyYieldsJsonTypeName() {
        assertThatThrownBy(() -> WikiRequestBinder.readJsonBody(MAPPER, "[1,2]"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).appError().businessCode())
                            .isEqualTo(WikiCode.REQUEST_BODY_INVALID.code());
                    assertThat(((BizException) e).appError().messageArgs())
                            .containsExactly("expected JSON object, got array");
                });
        assertThatThrownBy(() -> WikiRequestBinder.readJsonBody(MAPPER, "\"s\""))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).appError().businessCode())
                            .isEqualTo(WikiCode.REQUEST_BODY_INVALID.code());
                    assertThat(((BizException) e).appError().messageArgs())
                            .containsExactly("expected JSON object, got string");
                });
    }

    @Test
    void emptyBodyKeepsEofMessage() {
        assertThatThrownBy(() -> WikiRequestBinder.readJsonBody(MAPPER, " "))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).appError().businessCode())
                            .isEqualTo(WikiCode.REQUEST_BODY_INVALID.code());
                    assertThat(((BizException) e).appError().messageArgs()).containsExactly("EOF");
                });
    }
}
