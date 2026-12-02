package com.ragagent.knowledge.service.base;

import com.ragagent.framework.error.BizException;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.KnowledgeBase;
import java.util.Objects;

/**
 * KB 间传输兼容性规则（clone / move / copy 共用）：类型、embedding 模型与向量库归属。
 *
 * <p>纯静态判定，不访问仓储；错误码与判定顺序是对外契约的一部分。</p>
 */
public final class KnowledgeBaseCompatibility {

    private KnowledgeBaseCompatibility() {}

    public static void validateKBTransferCompatibility(KnowledgeBase source, KnowledgeBase target,
                                                       String mode) {
        if (!source.getType().equals(target.getType())) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_TYPE, 400);
        }
        if (!Objects.equals(source.getEmbeddingModelId(),
                target.getEmbeddingModelId())) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_EMBEDDING, 400);
        }
        if (!"reuse_vectors".equals(mode) && !"reparse".equals(mode)) {
            throw BizException.of(KnowledgeCode.MOVE_MODE_INVALID, 400, mode);
        }
        if ("reuse_vectors".equals(mode) && !sharesStoreWith(source, target)) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_STORE, 400);
        }
    }

    /** clone（无 mode）的兼容性判定：mode 传 null 跳过 move 专属检查。 */
    public static void validateCloneCompatibility(KnowledgeBase source, KnowledgeBase target) {
        if (!source.getType().equals(target.getType())) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_TYPE, 400);
        }
        if (!Objects.equals(source.getEmbeddingModelId(),
                target.getEmbeddingModelId())) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_EMBEDDING, 400);
        }
        if (!sharesStoreWith(source, target)) {
            throw BizException.of(KnowledgeCode.KB_INCOMPATIBLE_STORE, 400);
        }
    }

    /** 两边都没绑定（null/空串）视为共享。 */
    static boolean sharesStoreWith(KnowledgeBase a, KnowledgeBase b) {
        Long sa = a == null ? null : a.getVectorStoreId();
        Long sb = b == null ? null : b.getVectorStoreId();
        if (sa == null && sb == null) {
            return true;
        }
        return sa != null && sa.equals(sb);
    }
}
