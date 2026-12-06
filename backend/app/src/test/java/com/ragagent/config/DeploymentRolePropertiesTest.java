package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

/**
 * 部署角色开关的解析链：一个 {@code RAGAGENT_WORKER_ENABLED} 必须同时驱动
 * JobRunr 执行器、outbox 中继条件键与 IM 渠道启动。
 *
 * <p>三者分裂的后果是静默的：api 若仍起 outbox 中继，会与 worker 各自 enqueue 同一批
 * pending 行；若仍起 JobRunr worker，则"只扩 API"变成"连任务一起扩"。所以这里钉住
 * {@code application.yml} 的占位符链，而不是信任注释。</p>
 *
 * <p>用 {@link StandardEnvironment} 手工装载主配置（测试 classpath 的
 * {@code application.yml} 是另一份测试配置，会遮蔽主配置），并剔除 JVM 自带的
 * 系统环境/系统属性，保证结果只取决于被测的三行配置。</p>
 */
class DeploymentRolePropertiesTest {

    private static final String WORKER_KEY = "ragagent.worker-enabled";
    private static final String SCHEDULER_KEY = "jobrunr.job-scheduler.enabled";
    private static final String SERVER_KEY = "jobrunr.background-job-server.enabled";

    @Test
    @DisplayName("默认单容器：三处开关全部为 true")
    void defaultIsSingleContainer() throws IOException {
        StandardEnvironment env = mainConfigEnvironment(null, null);

        assertThat(env.getProperty(WORKER_KEY)).isEqualTo("true");
        assertThat(env.getProperty(SCHEDULER_KEY)).isEqualTo("true");
        assertThat(env.getProperty(SERVER_KEY)).isEqualTo("true");
    }

    @Test
    @DisplayName("api 角色：一个环境变量同时关掉执行器、中继与长连接")
    void apiRoleTurnsOffAllThree() throws IOException {
        StandardEnvironment env = mainConfigEnvironment("false", null);

        assertThat(env.getProperty(WORKER_KEY)).isEqualTo("false");
        assertThat(env.getProperty(SCHEDULER_KEY)).isEqualTo("false");
        assertThat(env.getProperty(SERVER_KEY)).isEqualTo("false");
    }

    @Test
    @DisplayName("旧名 JOBRUNR_WORKER_ENABLED 仍可作为回落")
    void legacyNameStillWorks() throws IOException {
        StandardEnvironment env = mainConfigEnvironment(null, "false");

        assertThat(env.getProperty(WORKER_KEY)).isEqualTo("false");
        assertThat(env.getProperty(SCHEDULER_KEY)).isEqualTo("false");
        assertThat(env.getProperty(SERVER_KEY)).isEqualTo("false");
    }

    @Test
    @DisplayName("outbox 租约默认 30 分钟，且可被 RAGAGENT_OUTBOX_LEASE_MINUTES 覆盖")
    void outboxLeaseIsConfigurable() throws IOException {
        assertThat(mainConfigEnvironment(null, null)
                .getProperty("ragagent.outbox.dispatch-lease-minutes"))
                .as("键名写错会让运维覆盖静默失效")
                .isEqualTo("30");

        StandardEnvironment overridden = mainConfigEnvironment(null, null);
        overridden.getPropertySources().addFirst(
                new MapPropertySource("test-env-lease",
                        Map.of("RAGAGENT_OUTBOX_LEASE_MINUTES", "45")));
        assertThat(overridden.getProperty("ragagent.outbox.dispatch-lease-minutes"))
                .isEqualTo("45");
    }

    /** 装载主配置；可选注入新名/旧名两个环境变量。 */
    private StandardEnvironment mainConfigEnvironment(String workerEnabled, String legacyWorkerEnabled)
            throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader()
                .load("application", new FileSystemResource(resolveMainConfig()))
                .forEach(env.getPropertySources()::addLast);
        if (workerEnabled != null) {
            env.getPropertySources().addFirst(
                    new MapPropertySource("test-env", Map.of("RAGAGENT_WORKER_ENABLED", workerEnabled)));
        }
        if (legacyWorkerEnabled != null) {
            env.getPropertySources().addFirst(
                    new MapPropertySource("test-env-legacy", Map.of("JOBRUNR_WORKER_ENABLED", legacyWorkerEnabled)));
        }
        return env;
    }

    /**
     * 主配置的位置随 surefire 工作目录变化（模块目录或仓库根都出现过），
     * 两处候选依次探测，避免把测试钉死在某个启动方式上。
     */
    private static Path resolveMainConfig() {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        List<Path> candidates = List.of(
                cwd.resolve("src/main/resources/application.yml"),
                cwd.resolve("backend/app/src/main/resources/application.yml"));
        return candidates.stream()
                .filter(Files::exists)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("找不到主配置 application.yml，cwd=" + cwd));
    }
}
