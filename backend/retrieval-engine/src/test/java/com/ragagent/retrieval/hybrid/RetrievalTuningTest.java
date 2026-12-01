package com.ragagent.retrieval.hybrid;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.retrieval.spi.RetrievalTuning;
import org.junit.jupiter.api.Test;

class RetrievalTuningTest {

    @Test
    void effectiveDefaultsMatchLegacyRules() {
        RetrievalTuning zero = new RetrievalTuning(0, 0, 0);
        assertThat(zero.effectiveRrfK()).isEqualTo(60);
        assertThat(zero.effectiveVectorWeight()).isEqualTo(0.7);
        assertThat(zero.effectiveKeywordWeight()).isEqualTo(0.3);

        RetrievalTuning custom = new RetrievalTuning(20, 1.0, 0.2);
        assertThat(custom.effectiveRrfK()).isEqualTo(20);
        assertThat(custom.effectiveVectorWeight()).isEqualTo(1.0);
        assertThat(custom.effectiveKeywordWeight()).isEqualTo(0.2);

        assertThat(RetrievalTuning.DEFAULTS.effectiveRrfK()).isEqualTo(60);
    }
}
