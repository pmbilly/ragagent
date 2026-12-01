package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.dto.faq.FaqImportProgress;

/** 批次执行失败：携带失败时的最新进度，由执行服务统一落 failed 终态。 */
final class FaqImportBatchFailure extends RuntimeException {

    private final FaqImportProgress progress;

    FaqImportBatchFailure(FaqImportProgress progress, String message) {
        super(message);
        this.progress = progress;
    }

    FaqImportProgress progress() {
        return progress;
    }
}
