package com.ragagent.storage.api;

/**
 * 用户头像文件面：随机文件名 + 位图字节。
 *
 * <p>头像要能被 {@code <img src>} 直接引用（浏览器不会为图片请求带认证头），
 * 因此文件名本身就是不可猜测的访问凭据；认证域只保存随机名与清理旧文件，
 * 公开读路由由存储域提供。</p>
 */
public interface AvatarAssetPort {

    /** 已保存的头像内容。 */
    record Asset(byte[] data, String contentType) {
    }

    /**
     * 落盘并返回随机文件名（{@code <32 位 hex>.<ext>}）。
     *
     * @param extension 白名单扩展名：png / jpg / webp / gif
     */
    String save(byte[] data, String extension);

    /** 读取；文件名非法或不存在返回 {@code null}。 */
    Asset read(String fileName);

    /** 删除；文件名非法或不存在时静默返回。 */
    void delete(String fileName);
}
