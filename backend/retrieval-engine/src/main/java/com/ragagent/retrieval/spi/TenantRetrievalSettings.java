package com.ragagent.retrieval.spi;

import java.util.List;

/** 检索域读取的租户设置：有效引擎与检索调参（强类型）。 */
public interface TenantRetrievalSettings {

    List<RetrievalDriverRef> effectiveEngines(long tenantId);

    RetrievalTuning tuning(long tenantId);
}
