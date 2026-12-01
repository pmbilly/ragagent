package com.ragagent.session;

import com.ragagent.modelruntime.api.ModelContextFactory;
import com.ragagent.modelruntime.context.Registry;

/** 测试用模型上下文工厂（生产由 EngineAssemblyConfig 提供）。 */
public final class ModelContextTestSupport {

    private ModelContextTestSupport() {
    }

    public static ModelContextFactory factory() {
        return Registry::new;
    }
}
