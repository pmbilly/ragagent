package com.ragagent.memory.service.recall;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.auth.api.MemoryKinds;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.vector.MemoryVectorHit;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * {@link MemoryRecallSelector} 的纯函数部分
 * （{@code mergeVectorHits} / {@code selectResidentInterests}）。
 *
 * <p>期望值全部实测钉死。</p>
 */
class MemoryRecallSelectorTest {

    private static Long lid(String id) {
        return Long.valueOf(id.replaceAll("[^0-9]", ""));
    }

    private static MemoryItem item(String id, String kind, String topic, String content) {
        MemoryItem it = new MemoryItem();
        it.setId(lid(id));
        it.setKind(kind);
        it.setTopic(topic);
        it.setContent(content);
        it.setValidFrom(OffsetDateTime.parse("2026-03-01T00:00:00Z"));
        return it;
    }

    private static List<String> ids(List<MemoryItem> items) {
        List<String> out = new ArrayList<>();
        for (MemoryItem it : items) {
            out.add(it == null ? "<nil>" : String.valueOf(it.getId()));
        }
        return out;
    }

    private static MemoryItem i1() {
        return item("1", MemoryKinds.KIND_FACT, "在用的数据库", "生产库用的是 MySQL");
    }

    private static MemoryItem i2() {
        return item("2", MemoryKinds.KIND_TASK, "在做的重构", "重构支付流程，计划本周完成");
    }

    private static MemoryItem i3() {
        return item("3", MemoryKinds.KIND_INTEREST, "医疗影像后端", "医疗影像后端");
    }

    private static MemoryItem i5() {
        return item("5", MemoryKinds.KIND_FACT, "", "PostgreSQL 17");
    }

    @Nested
    @DisplayName("mergeVectorHits")
    class MergeHits {

        @Test
        void growsThePoolWithMatchesItDidNotContain() {
            List<MemoryItem> pool = new ArrayList<>(List.of(i1(), i2(), i3()));
            List<MemoryVectorHit> hits = List.of(
                    new MemoryVectorHit(i2(), 0.9),
                    new MemoryVectorHit(i5(), 0.8), // 池子外
                    new MemoryVectorHit(i1(), 0.7),
                    new MemoryVectorHit(null, 0.6));

            MemoryRecallSelector.MergedHits merged =
                    MemoryRecallSelector.mergeVectorHits(pool, hits, null);

            // 实测：ranking [1,3,0]、pool ["1","2","3","5"]、added 1
            assertThat(merged.ranking()).containsExactly(1, 3, 0);
            assertThat(ids(merged.pool())).containsExactly("1", "2", "3", "5");
            assertThat(merged.added()).isEqualTo(1);
            // 池子外的匹配被**追加**到原池子的副本上，原列表不动
            assertThat(ids(pool)).containsExactly("1", "2", "3");
        }

        @Test
        void excludedIdsAreDroppedBeforeTheyEnterTheRanking() {
            List<MemoryItem> pool = new ArrayList<>(List.of(i1(), i2(), i3()));
            List<MemoryVectorHit> hits = List.of(
                    new MemoryVectorHit(i2(), 0.9),
                    new MemoryVectorHit(i5(), 0.8),
                    new MemoryVectorHit(i1(), 0.7));

            MemoryRecallSelector.MergedHits merged =
                    MemoryRecallSelector.mergeVectorHits(pool, hits, Set.of(1L));

            // 实测：ranking [1,3]、pool ["1","2","3","5"]、added 1
            assertThat(merged.ranking()).containsExactly(1, 3);
            assertThat(ids(merged.pool())).containsExactly("1", "2", "3", "5");
            assertThat(merged.added()).isEqualTo(1);
        }

        @Test
        void noHitsMeansNullRankingAndTheOriginalPool() {
            List<MemoryItem> pool = new ArrayList<>(List.of(i1(), i2(), i3()));
            MemoryRecallSelector.MergedHits merged =
                    MemoryRecallSelector.mergeVectorHits(pool, null, null);

            // 实测：ranking null、pool ["1","2","3"]、added 0
            assertThat(merged.ranking()).isNull();
            assertThat(ids(merged.pool())).containsExactly("1", "2", "3");
            assertThat(merged.added()).isZero();
        }
    }

    @Nested
    @DisplayName("selectResidentInterests")
    class ResidentInterests {

        @Test
        void reportsOnlyTheQuestionsOwnMatchesAndInjectsTheRestAsFiller() {
            // ⚠️ 不能用 List.of(i3(), null)：它拒绝 null 元素（列表需允许 null 条目）。
            List<MemoryItem> interests = new ArrayList<>();
            interests.add(i3());
            interests.add(null);
            MemoryRecallSelector.Selected picked =
                    MemoryRecallSelector.selectResidentInterests("医疗影像的分割怎么调", interests, 5);

            // 实测：selected ["3","<nil>"]、relevant ["3"]
            // —— 上限还有位置，所以 null 那条也被填进去了；但只有真的匹配上的进 relevant。
            assertThat(ids(picked.selected())).containsExactly("3", "<nil>");
            assertThat(ids(picked.relevant())).containsExactly("3");
        }

        @Test
        void fillsFromRepositoryOrderWhenNothingMatches() {
            // ⚠️ 不能用 List.of(i3(), null)：它拒绝 null 元素（列表需允许 null 条目）。
            List<MemoryItem> interests = new ArrayList<>();
            interests.add(i3());
            interests.add(null);
            MemoryRecallSelector.Selected picked =
                    MemoryRecallSelector.selectResidentInterests("完全无关的问题", interests, 1);

            // 实测：selected ["3"]、relevant []
            assertThat(ids(picked.selected())).containsExactly("3");
            assertThat(picked.relevant()).isEmpty();
        }

        @Test
        void emptyInputsProduceEmptyOutputs() {
            // 实测：selected []、relevant []
            MemoryRecallSelector.Selected picked =
                    MemoryRecallSelector.selectResidentInterests("q", null, 5);
            assertThat(picked.selected()).isNull();
            assertThat(picked.relevant()).isNull();

            picked = MemoryRecallSelector.selectResidentInterests("q", List.of(i3()), 0);
            assertThat(picked.selected()).isNull();
        }
    }
}
