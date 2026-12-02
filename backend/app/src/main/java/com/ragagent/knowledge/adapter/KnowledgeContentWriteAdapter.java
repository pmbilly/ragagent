package com.ragagent.knowledge.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.document.DocumentImportService;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** {@link KnowledgeContentWritePort} 的域侧实现：建行、落文件、更新元数据。 */
@Component
public class KnowledgeContentWriteAdapter implements KnowledgeContentWritePort {

    private static final ObjectMapper METADATA_MAPPER = JsonMappers.lenient();

    private final DocumentImportService documentImport;
    private final TenantFileStorage tenantFileStorage;
    private final KnowledgeRepository knowledgeRepository;

    public KnowledgeContentWriteAdapter(DocumentImportService documentImport,
                                        TenantFileStorage tenantFileStorage,
                                        KnowledgeRepository knowledgeRepository) {
        this.documentImport = documentImport;
        this.tenantFileStorage = tenantFileStorage;
        this.knowledgeRepository = knowledgeRepository;
    }

    @Override
    public KnowledgeRowView createFromPassageSync(String kbId, List<String> passages, String channel) {
        return KnowledgeRowViews.rowView(documentImport.createFromPassageSync(kbId, passages, channel));
    }

    @Override
    public KnowledgeRowView createFromFile(String kbId, byte[] fileContent, String fileName,
            String displayName, Object customMetadata, String channel) {
        return KnowledgeRowViews.rowView(documentImport.createFromFile(kbId, fileContent, fileName,
                displayName, JsonMappers.toJsonNode(customMetadata), channel));
    }

    @Override
    public byte[] readKnowledgeFile(long tenantId, String filePath) {
        return tenantFileStorage.read(tenantId, filePath);
    }

    @Override
    public void insertKnowledge(KnowledgeRowView knowledge) {
        knowledgeRepository.insert(KnowledgeRowViews.toEntity(knowledge));
    }

    @Override
    public String saveKnowledgeFile(long tenantId, String knowledgeId, String fileName, byte[] content) {
        return tenantFileStorage.save(tenantId, knowledgeId, fileName, content);
    }

    @Override
    public void deleteKnowledgeFile(long tenantId, String knowledgeId, String filePath) {
        tenantFileStorage.delete(tenantId, knowledgeId, filePath);
    }

    @Override
    public void updateKnowledgeMetadataRow(KnowledgeRowView knowledge, Map<String, String> metadata) {
        knowledgeRepository.updateMetadataRow(IdCodec.required(knowledge.getId(), "knowledge_id"),
                knowledge.getTenantId(),
                metadataNode(metadata));
    }

    /** metadata map → JSON 节点（自 datasource 侧 verbatim 搬入）。 */
    private static JsonNode metadataNode(Map<String, String> metadata) {
        ObjectNode node = METADATA_MAPPER.createObjectNode();
        if (metadata != null) {
            for (Map.Entry<String, String> e : metadata.entrySet()) {
                node.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        return node;
    }
}
