package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.retrieval.spi.RetrievalDriverRef;
import com.ragagent.retrieval.spi.RetrievalTuning;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RetrievalTenantSettingsAdapterTest {

    private final TenantConfigLookup lookup = mock(TenantConfigLookup.class);
    private final RetrievalTenantSettingsAdapter adapter = new RetrievalTenantSettingsAdapter(lookup);

    @Test
    void parsesEngineRowsAndKeepsUnknownForRetrievalValidation() {
        when(lookup.retrieverEngines(7L)).thenReturn(Map.of("engines", List.of(
                Map.of("retriever_type", "vector", "retriever_engine_type", "postgres"),
                Map.of("retriever_type", "keywords", "retriever_engine_type", "unknown"))));
        assertThat(adapter.effectiveEngines(7L)).containsExactly(
                new RetrievalDriverRef("vector", "postgres"),
                new RetrievalDriverRef("keywords", "unknown"));
    }

    @Test
    void missingOrEmptyEngineConfigFallsBackToEmptyList() {
        when(lookup.retrieverEngines(7L)).thenReturn(null);
        assertThat(adapter.effectiveEngines(7L)).isEmpty();
        when(lookup.retrieverEngines(7L)).thenReturn(Map.of("engines", List.of()));
        assertThat(adapter.effectiveEngines(7L)).isEmpty();
    }

    @Test
    void tuningParsesLegacyFieldsAndNullDefaults() {
        when(lookup.retrievalConfig(7L)).thenReturn(Map.of(
                "rrfK", 20, "rrfVectorWeight", 0.8, "rrfKeywordWeight", 0.2));
        assertThat(adapter.tuning(7L)).isEqualTo(new RetrievalTuning(20, 0.8, 0.2));
        when(lookup.retrievalConfig(7L)).thenReturn(null);
        assertThat(adapter.tuning(7L)).isEqualTo(RetrievalTuning.DEFAULTS);
    }
}
