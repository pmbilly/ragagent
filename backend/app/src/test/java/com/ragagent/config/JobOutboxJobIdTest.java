package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** outbox 行到 JobRunr job id 的映射：同一行恒定、不同行不撞。 */
class JobOutboxJobIdTest {

    @Test
    @DisplayName("同一 outbox 行恒得同一 job id，不同行不撞")
    void jobIdIsStablePerOutboxRow() {
        assertThat(JobOutboxRelay.jobIdFor(42L))
                .as("重投必须复用同一 id，否则 JobRunr 无法忽略重复")
                .isEqualTo(JobOutboxRelay.jobIdFor(42L));
        assertThat(JobOutboxRelay.jobIdFor(42L)).isNotEqualTo(JobOutboxRelay.jobIdFor(43L));
    }
}
