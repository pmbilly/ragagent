package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.task.JobOutboxRepository;
import java.lang.reflect.Field;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 领取语句的并发契约：行锁 + {@code SKIP LOCKED} + 领取即置 dispatched/写租约。
 *
 * <p>为什么用文本守卫而不是只靠并发用例：{@code JobOutboxExecutionIT#concurrentClaimsAreDisjoint}
 * 只能证明"正常时序下两个中继不重叠"。实测把 {@code FOR UPDATE SKIP LOCKED} 删掉后它仍然绿——
 * 两个领取窗口太窄，压不出交错。而真实故障（重复投递）恰恰发生在交错时，所以把安全前提
 * 直接钉在语句上：删掉行锁，本用例立刻红。</p>
 */
class OutboxClaimSqlGuardTest {

    @Test
    @DisplayName("claim 语句带 FOR UPDATE SKIP LOCKED，并同时置 dispatched 与租约")
    void claimSqlCarriesRowLockAndLease() throws Exception {
        Field field = JobOutboxRepository.class.getDeclaredField("CLAIM");
        field.setAccessible(true);
        String sql = (String) field.get(null);

        assertThat(sql)
                .as("没有行锁 + SKIP LOCKED 时，并发中继会各自领到同一批 pending 行并重复 enqueue")
                .containsIgnoringCase("for update skip locked");
        assertThat(sql)
                .as("领取必须同时写状态，否则下一轮还会被当成 pending")
                .contains("status = 'dispatched'")
                .contains("dispatched_at = now()");
    }
}
