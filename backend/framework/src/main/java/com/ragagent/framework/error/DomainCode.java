package com.ragagent.framework.error;

/**
 * 域业务码公共接口：十位业务码 {@code 1 + 系统号 001 + 模块号 3 位 + 序号 3 位}。
 *
 * <p>各域在自己 {@code api} 包里以 {@code <Domain>Code} 枚举实现（framework 通用错误为
 * {@link FrameworkCode}），域配置类启动时经 {@link CodeCache#register} 注册；
 * 重复数字码、非法模块段在启动即失败。</p>
 *
 * <p>文案 key **确定性派生**为 {@code code_<业务码>}（{@link #messageKey()}），
 * 不允许第二套语义 key；HTTP 状态在 {@code AppError} 上独立表达传输语义。</p>
 */
public interface DomainCode {

    /** 十位业务码。 */
    int code();

    /** 文案 key：由业务码确定性派生，不是可随意传入的第二套标识。 */
    default String messageKey() {
        return "code_" + code();
    }
}
