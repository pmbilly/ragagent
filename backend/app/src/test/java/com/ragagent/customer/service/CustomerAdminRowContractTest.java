package com.ragagent.customer.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * 管理面客户行的字段集契约：只到账号维度（计数与脱敏标识），**没有任何记忆内容字段**。
 *
 * <p>产品承诺「宿主可管客户账号，但读不到客户私人记忆」。字段集是这份承诺的代码面——
 * 一旦有人往 {@code CustomerRow} 加 {@code memoryItems}/{@code lastMemory}/{@code notes}
 * 之类的字段，本测试先红，而不是等隐私泄漏上线。</p>
 */
class CustomerAdminRowContractTest {

    private static final Set<String> ALLOWED = Set.of(
            "id", "displayName", "status", "identifierMasked",
            "memoryCount", "sessionCount", "messageCount",
            "lastActiveAt", "createdAt", "updatedAt");

    private static final Set<String> MEMORY_CONTENT_LIKE = Set.of(
            "memory", "memories", "memoryItems", "memoryContent", "lastMemory",
            "subjectId", "notes", "content");

    @Test
    void customerRowExposesOnlyAccountLevelFields() {
        List<String> components = Arrays.stream(CustomerAdminService.CustomerRow.class
                        .getRecordComponents())
                .map(RecordComponent::getName)
                .toList();

        assertThat(components)
                .as("客户管理面只回账号维度；新增字段必须先过隐私评审")
                .containsExactlyInAnyOrderElementsOf(ALLOWED);
        assertThat(components.stream().map(name -> name.toLowerCase()).collect(Collectors.toSet()))
                .as("字段名不得暗示记忆内容")
                .doesNotContainAnyElementsOf(MEMORY_CONTENT_LIKE);
    }

    @Test
    void deleteOutcomeCarriesOnlyCounts() {
        List<String> components = Arrays.stream(CustomerAdminService.DeleteOutcome.class
                        .getRecordComponents())
                .map(RecordComponent::getName)
                .toList();

        assertThat(components).containsExactly("memoriesErased", "sessionsDeleted");
    }
}
