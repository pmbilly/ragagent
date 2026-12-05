package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.task.JobOutboxRepository;
import java.util.List;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * relay 装配回归：{@code JobRequestScheduler} 由 JobRunr 自动配置提供，
 * 普通组件上的 {@code @ConditionalOnBean} 在扫描期求值会永远看不到它。
 * 本测试用 ApplicationContextRunner 复现「用户配置在前、自动配置在后」的顺序。
 */
class JobOutboxRelayWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("jobrunr.job-scheduler.enabled=true")
            .withBean(JobOutboxRepository.class, () -> {
                JobOutboxRepository repository = mock(JobOutboxRepository.class);
                when(repository.pending(anyInt())).thenReturn(List.of());
                return repository;
            })
            .withUserConfiguration(RelayConfig.class)
            .withConfiguration(AutoConfigurations.of(FakeJobRunrAutoConfiguration.class));

    @Test
    void relayIsRegisteredEvenWhenSchedulerComesFromAutoConfiguration() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(JobRequestScheduler.class);
            assertThat(context).hasSingleBean(JobOutboxRelay.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @Import(JobOutboxRelay.class)
    static class RelayConfig {
    }

    @AutoConfiguration
    static class FakeJobRunrAutoConfiguration {

        @Bean
        JobRequestScheduler jobRequestScheduler() {
            return mock(JobRequestScheduler.class);
        }
    }
}
