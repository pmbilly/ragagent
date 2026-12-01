package com.ragagent.retrieval.spi;

/** 租户级检索调参（RRF 参数）。 */
public record RetrievalTuning(int rrfK, double rrfVectorWeight, double rrfKeywordWeight) {

    public static final RetrievalTuning DEFAULTS = new RetrievalTuning(60, 0.7, 0.3);

    public int effectiveRrfK() {
        return rrfK <= 0 ? 60 : rrfK;
    }

    public double effectiveVectorWeight() {
        if (rrfVectorWeight == 0 && rrfKeywordWeight == 0) {
            return 0.7;
        }
        return rrfVectorWeight <= 0 ? 0.7 : rrfVectorWeight;
    }

    public double effectiveKeywordWeight() {
        if (rrfVectorWeight == 0 && rrfKeywordWeight == 0) {
            return 0.3;
        }
        return rrfKeywordWeight <= 0 ? 0.3 : rrfKeywordWeight;
    }
}
