package com.ragagent.datasource.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.datasource.api.DataSourceCode;
import com.ragagent.framework.error.BizException;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseWritePort;
import com.ragagent.knowledge.api.chunk.KnowledgeTagView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 自动标签生产实现（按名称查找或创建标签）：
 * 空参 400 文案、KB 缺失 404、同名直取不建、缺名走 createTag。
 */
class KnowledgeTagAutoTagProviderTest {

    private KnowledgeBaseReadPort kbRead;
    private KnowledgeBaseWritePort kbWrite;
    private KnowledgeTagAutoTagProvider provider;

    @BeforeEach
    void setUp() {
        kbRead = mock(KnowledgeBaseReadPort.class);
        kbWrite = mock(KnowledgeBaseWritePort.class);
        provider = new KnowledgeTagAutoTagProvider(kbRead, kbWrite);
    }

    @Test
    void blankArgsThrowBadRequestWithGoText() {
        assertThatThrownBy(() -> provider.findOrCreateTagId("kb-1", "  "))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(DataSourceCode.TAG_TARGET_REQUIRED.code());
        assertThatThrownBy(() -> provider.findOrCreateTagId("", "tag"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void missingKbThrowsNotFound() {
        when(kbRead.getAllTenantById("kb-1")).thenReturn(null);
        assertThatThrownBy(() -> provider.findOrCreateTagId("kb-1", "tag"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).appError().businessCode())
                .isEqualTo(DataSourceCode.KB_NOT_FOUND.code());
    }

    @Test
    void existingTagIsReusedWithoutCreate() {
        KnowledgeBaseRowView kb = new KnowledgeBaseRowView();
        kb.setId("kb-1");
        kb.setTenantId(10002L);
        when(kbRead.getAllTenantById("kb-1")).thenReturn(kb);
        KnowledgeTagView existing = new KnowledgeTagView("tag-1", "kb-1", 10002L, "tag", null, 0);
        when(kbWrite.findKnowledgeTagByName(10002L, "kb-1", "tag")).thenReturn(existing);

        assertThat(provider.findOrCreateTagId("kb-1", " tag ")).isEqualTo("tag-1");
        verify(kbWrite, never()).createKnowledgeTag(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void missingTagIsCreatedViaCreateTag() {
        KnowledgeBaseRowView kb = new KnowledgeBaseRowView();
        kb.setId("kb-1");
        kb.setTenantId(10002L);
        when(kbRead.getAllTenantById("kb-1")).thenReturn(kb);
        when(kbWrite.findKnowledgeTagByName(10002L, "kb-1", "tag")).thenReturn(null);
        KnowledgeTagView created = new KnowledgeTagView("tag-new", "kb-1", 10002L, "tag", null, 0);
        when(kbWrite.createKnowledgeTag("kb-1", "tag", null, 0)).thenReturn(created);

        assertThat(provider.findOrCreateTagId("kb-1", "tag")).isEqualTo("tag-new");
    }
}
