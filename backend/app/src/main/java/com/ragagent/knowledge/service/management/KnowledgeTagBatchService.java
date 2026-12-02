package com.ragagent.knowledge.service.management;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.KnowledgeAccessService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 知识库标签批量更新：一次授权范围校验、一次标签读取、逐条删旧插新。
 *
 * <p>事务边界在本方法；{@code authorizedKBID} 为空表示未显式给 kb_id，由首条 knowledge
 * 推导授权范围。</p>
 */
@Service
public class KnowledgeTagBatchService {

    private final KnowledgeAccessService access;
    private final KnowledgeFolderService folderService;
    private final KnowledgeTagRepository tagRepository;

    public KnowledgeTagBatchService(KnowledgeAccessService access,
                                    KnowledgeFolderService folderService,
                                    KnowledgeTagRepository tagRepository) {
        this.access = access;
        this.folderService = folderService;
        this.tagRepository = tagRepository;
    }

    @Transactional
    public void updateTagBatch(String authorizedKBId, Map<String, List<String>> updates) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        List<String> knowledgeIDs = new ArrayList<>(updates.keySet());
        knowledgeIDs.sort((a, b) -> Long.compare(IdCodec.required(a, "knowledge_id"),
                IdCodec.required(b, "knowledge_id")));
        // 授权 KB = 显式 kb_id；无 kb_id 时 = 首条（排序后最靠前的）knowledge 所属 KB
        Long grantedKbId = authorizedKBId == null || authorizedKBId.isEmpty()
                ? null : IdCodec.required(authorizedKBId, "knowledge_base_id");
        if (grantedKbId == null) {
            Knowledge first = access.getKnowledge(IdCodec.required(knowledgeIDs.get(0), "knowledge_id"));
            grantedKbId = first.getKnowledgeBaseId();
        }
        List<Knowledge> knowledgeList = folderService.loadKnowledgeWriteBatch(knowledgeIDs, grantedKbId);
        long tenantId = knowledgeList.get(0).getTenantId();

        if (authorizedKBId != null && !authorizedKBId.isEmpty()) {
            if (knowledgeList.size() != updates.size()) {
                throw BizException.of(KnowledgeCode.TAG_BATCH_SCOPE_DENIED, 403);
            }
            for (Knowledge k : knowledgeList) {
                if (!IdCodec.format(k.getKnowledgeBaseId()).equals(authorizedKBId)) {
                    throw BizException.of(KnowledgeCode.TAG_BATCH_KB_DENIED, 403,
                            IdCodec.format(k.getId()));
                }
            }
        }
        // 收集 + 校验标签
        Set<Long> tagIdSet = new TreeSet<>();
        for (List<String> tagIDs : updates.values()) {
            for (String tagId : tagIDs) {
                if (tagId != null && !tagId.isEmpty()) {
                    tagIdSet.add(IdCodec.required(tagId, "tag_id"));
                }
            }
        }
        Map<Long, KnowledgeTag> tagMap = new HashMap<>();
        if (!tagIdSet.isEmpty()) {
            List<KnowledgeTag> tags = tagRepository.listTagsByIds(tenantId, List.copyOf(tagIdSet));
            for (KnowledgeTag tag : tags) {
                tagMap.put(tag.getId(), tag);
            }
        }
        for (Knowledge k : knowledgeList) {
            List<String> tagIDs = updates.get(IdCodec.format(k.getId()));
            if (tagIDs == null) {
                continue;
            }
            for (String tagId : tagIDs) {
                if (tagId == null || tagId.isEmpty()) {
                    continue;
                }
                KnowledgeTag tag = tagMap.get(IdCodec.required(tagId, "tag_id"));
                if (tag == null) {
                    throw BizException.of(KnowledgeCode.TAG_NOT_FOUND_BATCH, 400, tagId);
                }
                if (tag.getTenantId() == null || tag.getTenantId() != tenantId
                        || !tag.getKnowledgeBaseId().equals(k.getKnowledgeBaseId())) {
                    throw BizException.of(KnowledgeCode.TAG_OUTSIDE_KB_BY_ID, 400,
                            tagId, IdCodec.format(k.getKnowledgeBaseId()));
                }
            }
        }
        for (String knowledgeId : knowledgeIDs) {
            setKnowledgeTags(knowledgeId, updates.get(knowledgeId), tenantId);
        }
    }

    /** 删旧 + 插新（空/重复 id 跳过）；租户归属从已校验的 knowledge 复制。 */
    private void setKnowledgeTags(String knowledgeId, List<String> tagIDs, long tenantId) {
        long kid = IdCodec.required(knowledgeId, "knowledge_id");
        tagRepository.deleteRelations(kid);
        if (tagIDs == null || tagIDs.isEmpty()) {
            return;
        }
        Set<Long> seen = new LinkedHashSet<>();
        for (String tagId : tagIDs) {
            if (tagId != null && !tagId.isEmpty()) {
                long tid = IdCodec.required(tagId, "tag_id");
                if (seen.add(tid)) {
                    tagRepository.insertRelation(kid, tid, tenantId);
                }
            }
        }
    }
}
