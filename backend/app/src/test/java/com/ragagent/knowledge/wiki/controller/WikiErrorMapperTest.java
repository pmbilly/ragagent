package com.ragagent.knowledge.wiki.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.knowledge.wiki.api.WikiPageNotFoundException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderConflictException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotEmptyException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotFoundException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * wiki 错误映射：按异常类型给出业务码，不依赖英文正文；已带业务码的异常原样上抛。
 */
class WikiErrorMapperTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(WikiCode.class, WikiCode.values());
        ErrorResponseCodeMapper.registerAll(WikiCode.values(),
                c -> ((WikiCode) c).legacyResponseCode());
    }

    private static void assertMapped(BizException mapped, WikiCode expectedCode) {
        assertEquals(expectedCode.code(), mapped.appError().businessCode());
        assertEquals(expectedCode.httpStatus(), mapped.appError().httpCode());
        assertEquals(expectedCode.legacyResponseCode(), mapped.appError().code());
    }

    @Test
    void folderSentinelsMapByType() {
        assertMapped(WikiErrorMapper.mapFolderError(new WikiFolderNotFoundException()),
                WikiCode.FOLDER_NOT_FOUND);
        assertMapped(WikiErrorMapper.mapFolderError(new WikiPageNotFoundException()),
                WikiCode.PAGE_NOT_FOUND_LOWER);
        assertMapped(WikiErrorMapper.mapFolderError(new WikiFolderConflictException()),
                WikiCode.FOLDER_CONFLICT);
        assertMapped(WikiErrorMapper.mapFolderError(new WikiFolderNotEmptyException()),
                WikiCode.FOLDER_NOT_EMPTY);
    }

    @Test
    void unknownFailuresUseStableInternalCode() {
        assertMapped(WikiErrorMapper.mapFolderError(new IllegalStateException("boom")),
                WikiCode.INTERNAL_ERROR);
        assertMapped(WikiErrorMapper.internal(new RuntimeException("boom")), WikiCode.INTERNAL_ERROR);
    }

    @Test
    void codedExceptionsPassThroughUnchanged() {
        BizException original = BizException.of(WikiCode.SLUG_REQUIRED, 400);
        assertSame(original, WikiErrorMapper.mapFolderError(original));
    }
}
