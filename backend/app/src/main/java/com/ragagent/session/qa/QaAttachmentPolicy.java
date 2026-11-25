package com.ragagent.session.qa;

/**
 * QA 附件上传上限的单一出处。
 *
 * <p>dev 缺省（100MB 上传闸门同形）；解析器与校验共用同一数值，
 * 避免「解析收下、校验拒绝」的口径分叉。</p>
 */
public final class QaAttachmentPolicy {

    private QaAttachmentPolicy() {
    }

    /** dev 缺省（100MB 上传闸门同形）。 */
    public static long maxFileBytes() {
        return 100L * 1024 * 1024;
    }
}
