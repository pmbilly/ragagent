package com.ragagent.arch;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * {@code -Pfast} 下跳过需要完整 Spring 上下文的测试与显式 {@code @Tag("slow")}。
 *
 * <p>只在系统属性 {@code ragagent.fast=true} 时生效；默认全量构建不改变任何测试的
 * 执行状态。全量门仍是 {@code mvn -B clean verify}（不带 {@code -Pfast}）。</p>
 */
public class FastModeCondition implements ExecutionCondition {

    private static final String FAST_PROPERTY = "ragagent.fast";

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (!Boolean.getBoolean(FAST_PROPERTY)) {
            return ConditionEvaluationResult.enabled("full suite");
        }
        if (isSlowTest(context)) {
            return ConditionEvaluationResult.disabled(
                    "fast mode: skip @SpringBootTest / @Tag(\"slow\")");
        }
        return ConditionEvaluationResult.enabled("fast mode");
    }

    private static boolean isSlowTest(ExtensionContext context) {
        Class<?> testClass = context.getTestClass().orElse(null);
        if (testClass != null) {
            for (Class<?> type = testClass; type != null && type != Object.class; type = type.getSuperclass()) {
                if (hasAnnotation(type, SpringBootTest.class, new HashSet<>()) || hasTag(type)) {
                    return true;
                }
            }
        }
        Method testMethod = context.getTestMethod().orElse(null);
        return testMethod != null
                && (hasAnnotation(testMethod, SpringBootTest.class, new HashSet<>()) || hasTag(testMethod));
    }

    private static boolean hasAnnotation(
            AnnotatedElement element, Class<? extends Annotation> target, Set<Class<?>> seen) {
        for (Annotation annotation : element.getAnnotations()) {
            Class<? extends Annotation> type = annotation.annotationType();
            if (type == target) {
                return true;
            }
            if (seen.add(type) && hasAnnotation(type, target, seen)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTag(AnnotatedElement element) {
        return element.getAnnotationsByType(Tag.class).length > 0;
    }
}
