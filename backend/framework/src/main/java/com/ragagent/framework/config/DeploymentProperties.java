package com.ragagent.framework.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 部署形态配置。
 *
 * <ul>
 *   <li>{@code RAGAGENT_EDITION} → {@code ragagent.edition}：版次，capabilities 端点原样下发
 *       （缺省 {@code standard}；{@code lite} 会关掉 auto-setup 等运维面）。</li>
 *   <li>{@code RAGAGENT_DEPLOYMENT_MODE} → {@code ragagent.deployment.mode}：是否生产部署。
 *       {@code production} 判为生产，兼容历史字面量 {@code release}，
 *       其余（含未设置）按非生产处理。</li>
 * </ul>
 *
 * <p>前缀是 {@code ragagent}（与 env 名同形）；同前缀下别的属性（{@code ragagent.tenant.*}
 * 等由各自配置类绑定）与本记录无字段对应，按 Spring 默认忽略未知字段处理。</p>
 */
@ConfigurationProperties(prefix = "ragagent")
public record DeploymentProperties(String edition, Deployment deployment) {

    /** {@code ragagent.deployment.*}。 */
    public record Deployment(String mode) {
    }

    /** 版次：未设/全空白 → {@code standard}。 */
    public String editionOrDefault() {
        return edition == null || edition.isBlank() ? "standard" : edition.trim();
    }

    /** 生产部署判定（{@code production} 或历史字面量 {@code release}）。 */
    public boolean isProduction() {
        if (deployment == null || deployment.mode() == null) {
            return false;
        }
        String mode = deployment.mode().trim();
        return "production".equalsIgnoreCase(mode) || "release".equalsIgnoreCase(mode);
    }
}
