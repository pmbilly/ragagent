package com.ragagent.storage.provider;

import java.io.InputStream;

/**
 * 文件服务接口：保存/读取/删除/复制 + 连通性自检 + 下载 URL。
 *
 * <p>路径一律是 <b>provider:// 形态</b>（如 {@code local://7/kb-1/1712.png}、{@code s3://…}）——
 * 由各后端自己解析；跨后端复制由各后端拒绝（{@link CrossBackendCopyException}）。</p>
 *
 * <p><b>错误通道</b>：失败折叠为运行时异常（与 Java 侧既有端口约定一致）；
 * 跨后端复制用专门的 {@link CrossBackendCopyException} 以便调用方按类型判定。</p>
 */
public interface FileService {

    /**
     * 上传件的最小面（文件名/大小/打开器/内容类型）。
     *
     * <p>{@code contentType} 为空时各后端按扩展名推断兜底。</p>
     */
    record UploadFile(String fileName, long size,
                      java.util.function.Supplier<InputStream> opener,
                      String contentType) {

        public UploadFile {
            contentType = contentType == null ? "" : contentType.trim();
        }

        /** 兼容构造：不带内容类型（由后端按扩展名推断）。 */
        public UploadFile(String fileName, long size,
                          java.util.function.Supplier<InputStream> opener) {
            this(fileName, size, opener, "");
        }
    }

    /** 后端可达且配置正确（目录存在 / bucket 可访问）。 */
    void checkConnectivity();

    /** 存上传件，返回 {@code provider://} 路径。 */
    String saveFile(UploadFile file, long tenantId, String knowledgeId);

    /**
     * 存字节数据到 exports 区，返回 {@code provider://} 路径。
     *
     * <p>{@code fileName} 是基名：所有 provider 都必须保留它并追加数字序号
     * （{@code <基名>_<序号><ext>}），不得用随机 UUID 覆盖——同一份媒体在
     * local / 云后端必须得到同一形态的地址。</p>
     *
     * <p>{@code temp=true} 表示临时区（可能过期；本地后端忽略该参数）。</p>
     */
    String saveBytes(byte[] data, long tenantId, String fileName, boolean temp);

    /** 按路径取文件（调用方负责关闭）。 */
    InputStream getFile(String filePath);

    /** 可直接加载的 http(s) URL；不支持时返回 {@code provider://} 路径。 */
    String getFileURL(String filePath);

    void deleteFile(String filePath);

    /** 复制到 {@code (tenantId, knowledgeId)} 名下的<b>新对象</b>。 */
    String copyFile(String srcPath, long tenantId, String knowledgeId);

    /** 源路径属于别的 provider。 */
    class CrossBackendCopyException extends RuntimeException {
        public CrossBackendCopyException(String message) {
            super(message);
        }
    }
}
