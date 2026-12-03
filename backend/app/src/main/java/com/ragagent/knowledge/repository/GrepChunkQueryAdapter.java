package com.ragagent.knowledge.repository;

import com.ragagent.framework.persistence.DatabaseDialects;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.chunk.GrepChunkQueryPort;
import com.ragagent.knowledge.mapper.GrepChunkMapper;
import com.ragagent.knowledge.mapper.row.GrepChunkRow;
import com.ragagent.knowledge.mapper.row.GrepKbScope;
import com.ragagent.knowledge.mapper.row.GrepTagScope;
import com.ragagent.knowledge.mapper.row.KnowledgeCountRow;
import com.ragagent.knowledge.mapper.row.KnowledgeTagPairRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * {@link GrepChunkQueryPort} 的 knowledge 实现：grep 的 SQL 全部在属主域 Mapper。
 *
 * <p>范围中的 tenant 由调用方解析后传入（旧 {@code kbTenantMap} 逻辑仍在
 * AgentToolKbBackends 侧）；正则方言在构造期探测一次。</p>
 */
@Component
public class GrepChunkQueryAdapter implements GrepChunkQueryPort {

    private final GrepChunkMapper mapper;
    private final DatabaseDialects.Kind kind;

    public GrepChunkQueryAdapter(GrepChunkMapper mapper, DataSource dataSource) {
        this.mapper = mapper;
        this.kind = DatabaseDialects.kind(dataSource);
    }

    @Override
    public List<GrepHit> grep(GrepScope scope, List<String> patterns) {
        List<Long> knowledgeIds = toLongIds(scope.knowledgeIds());
        List<GrepTagScope> tagScopes = new ArrayList<>();
        for (TagTarget target : scope.tagTargets()) {
            tagScopes.add(new GrepTagScope(
                    IdCodec.required(target.knowledgeBaseId(), "knowledge_base_id"),
                    target.tenantId(), toLongIds(target.tagIds())));
        }
        List<GrepKbScope> kbScopes = new ArrayList<>();
        for (KbTarget target : scope.kbTargets()) {
            kbScopes.add(new GrepKbScope(
                    IdCodec.required(target.knowledgeBaseId(), "knowledge_base_id"),
                    target.tenantId()));
        }
        List<GrepChunkRow> rows = switch (kind) {
            case POSTGRES -> mapper.grepPostgres(knowledgeIds, tagScopes, kbScopes, patterns);
            case H2 -> mapper.grepH2(knowledgeIds, tagScopes, kbScopes, patterns);
            case OTHER -> mapper.grepGeneric(knowledgeIds, tagScopes, kbScopes, patterns);
        };
        List<GrepHit> out = new ArrayList<>(rows.size());
        for (var row : rows) {
            out.add(new GrepHit(IdCodec.format(row.getId()), row.getContent(), row.getChunkIndex(),
                    IdCodec.format(row.getKnowledgeId()), IdCodec.format(row.getKnowledgeBaseId()),
                    row.getChunkType(), row.getMetadata(), row.getKnowledgeTitle()));
        }
        return out;
    }

    @Override
    public Map<String, Integer> countEnabledChunks(List<String> knowledgeIds) {
        List<Long> ids = toLongIds(knowledgeIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (KnowledgeCountRow row : mapper.countEnabledChunks(ids)) {
            out.put(IdCodec.format(row.getKnowledgeId()), row.getCnt());
        }
        return out;
    }

    @Override
    public Map<String, List<String>> tagIdsByKnowledgeIds(List<String> knowledgeIds) {
        List<Long> ids = toLongIds(knowledgeIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (KnowledgeTagPairRow row : mapper.tagIdsByKnowledgeIds(ids)) {
            out.computeIfAbsent(IdCodec.format(row.getKnowledgeId()), k -> new ArrayList<>())
                    .add(IdCodec.format(row.getTagId()));
        }
        return out;
    }

    private static List<Long> toLongIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            Long value = IdCodec.optional(id, "id");
            if (value != null) {
                out.add(value);
            }
        }
        return out;
    }
}
