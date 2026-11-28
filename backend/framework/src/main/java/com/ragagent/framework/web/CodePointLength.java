package com.ragagent.framework.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 按 Unicode 码点计长度的上限约束（{@code null} 视为通过）。
 *
 * <p>与 {@code @Size} 的区别：{@code @Size} 数 UTF-16 code unit，补充平面字符
 * （emoji 等）算 2；对"用户可见字符数"有语义的字段应使用本约束。</p>
 *
 * <p>默认文案沿用 {@code @Size} 的形态，全局处理器可按语言渲染为长度区间。</p>
 */
@Documented
@Constraint(validatedBy = CodePointLengthValidator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER,
        ElementType.RECORD_COMPONENT, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface CodePointLength {

    /** 码点上限（含）。 */
    int max();

    String message() default "size must be between 0 and {max}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
