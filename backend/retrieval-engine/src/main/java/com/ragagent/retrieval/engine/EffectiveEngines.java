package com.ragagent.retrieval.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.retrieval.api.VectorEngineTypes;
import com.ragagent.retrieval.spi.RetrievalDriverRef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 有效引擎解析——租户显式配置与 RETRIEVE_DRIVER 派生默认共用的映射表与派发规则。
 *
 * <p>工厂（{@code RetrieveEngineFactories} 的 env-store 分支）与
 * HybridSearch 的引擎路由共用本类，保证两边用<b>同一份</b>映射表与派发规则。</p>
 *
 * <p><b>只接受三种启用引擎</b>：postgres、elasticsearch（驱动名
 * {@code elasticsearch_v8} 或 {@code elasticsearch}）、milvus。显式配置或 env 指向
 * 停用/未知类型时抛 {@code ENGINE_TYPE_UNSUPPORTED}，不静默回退。</p>
 *
 * <p><b>RETRIEVE_DRIVER 未配置 → 空集 → 检索全关</b>（"No retrievable indexing pipelines"）。</p>
 */
public final class EffectiveEngines {

    private EffectiveEngines() {
    }

    /** 检索驱动 → 引擎参数的映射表（每驱动列出其支持的检索类型）。 */
    private static final Map<String, List<RetrieverEngineParams>> RETRIEVER_ENGINE_MAPPING =
            buildEngineMapping();

    private static Map<String, List<RetrieverEngineParams>> buildEngineMapping() {
        Map<String, List<RetrieverEngineParams>> m = new LinkedHashMap<>();
        m.put("postgres", List.of(
                new RetrieverEngineParams("keywords", EngineTypes.ENGINE_POSTGRES),
                new RetrieverEngineParams("vector", EngineTypes.ENGINE_POSTGRES)));
        m.put("elasticsearch_v8", List.of(
                new RetrieverEngineParams("keywords", EngineTypes.ENGINE_ELASTICSEARCH),
                new RetrieverEngineParams("vector", EngineTypes.ENGINE_ELASTICSEARCH)));
        // 新类型名直写也能用；与 elasticsearch_v8 等价。
        m.put("elasticsearch", List.of(
                new RetrieverEngineParams("keywords", EngineTypes.ENGINE_ELASTICSEARCH),
                new RetrieverEngineParams("vector", EngineTypes.ENGINE_ELASTICSEARCH)));
        m.put("milvus", List.of(
                new RetrieverEngineParams("vector", EngineTypes.ENGINE_MILVUS),
                new RetrieverEngineParams("keywords", EngineTypes.ENGINE_MILVUS)));
        return m;
    }

    /**
     * 租户显式配置优先，否则按
     * {@code RETRIEVE_DRIVER} 派生默认（驱动串由调用方注入，不读进程环境）。
     */
    public static List<RetrieverEngineParams> of(JsonNode retrieverEngines, String retrieveDriver) {
        if (retrieverEngines != null
                && retrieverEngines.has("engines")
                && retrieverEngines.get("engines").isArray()
                && !retrieverEngines.get("engines").isEmpty()) {
            List<RetrieverEngineParams> out = new ArrayList<>();
            for (JsonNode n : retrieverEngines.get("engines")) {
                String engineType = n.path("retriever_engine_type").asText("");
                requireSupported(engineType);
                out.add(new RetrieverEngineParams(
                        n.path("retriever_type").asText(""), engineType));
            }
            return out;
        }
        return defaults(retrieveDriver);
    }

    /** 强类型租户配置入口：非空逐项校验；空列表回落 RETRIEVE_DRIVER。 */
    public static List<RetrieverEngineParams> of(List<RetrievalDriverRef> refs, String retrieveDriver) {
        if (refs != null && !refs.isEmpty()) {
            List<RetrieverEngineParams> out = new ArrayList<>();
            for (RetrievalDriverRef ref : refs) {
                requireSupported(ref.engineType());
                out.add(new RetrieverEngineParams(ref.retrieverType(), ref.engineType()));
            }
            return out;
        }
        return defaults(retrieveDriver);
    }

    /** 按 RETRIEVE_DRIVER 逐段映射并去重；停用/未知驱动直接报错。 */
    public static List<RetrieverEngineParams> defaults(String driver) {
        List<RetrieverEngineParams> out = new ArrayList<>();
        if (driver == null || driver.isBlank()) {
            return out;
        }
        for (String d : driver.split(",")) {
            String segment = d.strip();
            if (segment.isEmpty()) {
                continue;
            }
            List<RetrieverEngineParams> params = RETRIEVER_ENGINE_MAPPING.get(segment);
            if (params == null) {
                throw unsupported(segment);
            }
            for (RetrieverEngineParams p : params) {
                boolean seen = out.stream().anyMatch(e ->
                        e.retrieverType().equals(p.retrieverType())
                                && e.retrieverEngineType().equals(p.retrieverEngineType()));
                if (!seen) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    /** 构建 store 绑定的检索参数时也要过同一道白名单（历史禁用行不静默丢）。 */
    private static void requireSupported(String engineType) {
        if (!VectorEngineTypes.ALL.contains(engineType)) {
            throw unsupported(engineType);
        }
    }

    private static BizException unsupported(String engineType) {
        return BizException.of(RetrievalCode.ENGINE_TYPE_UNSUPPORTED, 400, engineType);
    }

    /** {@link CompositeRetrieveEngine} 用到的那半：按检索类型判定。 */
    public static boolean supportsRetriever(List<RetrieverEngineParams> engines,
                                            String retrieverType) {
        return engines != null && engines.stream()
                .anyMatch(e -> e.retrieverType().equals(retrieverType));
    }
}
