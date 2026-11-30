package com.ragagent.modelruntime.api.context;

import static com.ragagent.modelruntime.api.context.ModelOutput.boolValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.intValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.mapsValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.stringSliceValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.stringValue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识类工具结果（文档信息 / 检索 / chunk 列表 / 图谱）的模型面渲染。
 *
 * <p>由 {@link ModelOutput} 调度；本类只处理知识域格式与句柄登记。</p>
 */
final class KnowledgeToolRendering {

    private KnowledgeToolRendering() {
    }

    static String modelDocumentInfoOutput(SourceRegistry r, List<Map<String, JsonNode>> rows, String fallback) {
        if (rows == null || rows.isEmpty()) {
            return r.compactKnownText(fallback);
        }
        StringBuilder b = new StringBuilder();
        b.append("<documents>\n");
        int count = 0;
        for (Map<String, JsonNode> row : rows) {
            String knowledgeId = stringValue(row, "knowledgeId");
            String docHandle = r.registerDocument(knowledgeId);
            if (boolValue(row, "isFaq")) {
                String chunkId = stringValue(row, "faqId");
                if (chunkId.isEmpty()) {
                    continue;
                }
                String title = SourceProtocol.firstNonEmpty(stringValue(row, "faqQuestion"), stringValue(row, "title"));
                SourceRegistry.ChunkReference ref = new SourceRegistry.ChunkReference();
                ref.chunkId = chunkId;
                ref.knowledgeId = knowledgeId;
                ref.documentTitle = title;
                ref.chunkType = "faq";
                String chunkHandle = r.registerChunk(ref);
                b.append("  <document id=\"").append(SourceProtocol.escapeAttr(docHandle)).append("\" type=\"faq\">\n");
                b.append("    <chunk id=\"").append(SourceProtocol.escapeAttr(chunkHandle)).append("\" type=\"faq\">\n");
                if (!title.isEmpty()) {
                    b.append("      <question>").append(SourceProtocol.escapeText(title)).append("</question>\n");
                }
                for (String answer : stringSliceValue(row.get("faqAnswers"))) {
                    b.append("      <answer>").append(SourceProtocol.escapeText(answer)).append("</answer>\n");
                }
                b.append("    </chunk>\n  </document>\n");
                count++;
                continue;
            }

            if (docHandle.isEmpty()) {
                continue;
            }
            b.append("  <document id=\"").append(SourceProtocol.escapeAttr(docHandle)).append("\"");
            String title = stringValue(row, "title");
            if (!title.isEmpty()) {
                b.append(" title=\"").append(SourceProtocol.escapeAttr(title)).append("\"");
            }
            String docType = stringValue(row, "type");
            if (!docType.isEmpty()) {
                b.append(" type=\"").append(SourceProtocol.escapeAttr(docType)).append("\"");
            }
            String fileType = stringValue(row, "fileType");
            if (!fileType.isEmpty()) {
                b.append(" fileType=\"").append(SourceProtocol.escapeAttr(fileType)).append("\"");
            }
            b.append(" chunkCount=\"").append(intValue(row, "chunkCount")).append("\">\n");
            String description = stringValue(row, "description");
            if (!description.isEmpty()) {
                b.append("    <description>").append(SourceProtocol.escapeText(description)).append("</description>\n");
            }
            b.append("  </document>\n");
            count++;
        }
        b.append("</documents>");
        if (count == 0) {
            return r.compactKnownText(fallback);
        }
        return b.toString();
    }

    /** 一个待渲染 chunk 的中间态。 */
    private static final class ModelChunk {
        String handle;
        String docHandle;
        String kbHandle;
        String title;
        String metadata;
        String chunkType;
        int index;
        String view;
        String match;
        String content;
        String question;
        List<String> answers = List.of();
        List<Map<String, JsonNode>> images = List.of();
        long totalChunks;
        int inputOrder;
    }

    static String modelKnowledgeOutput(SourceRegistry r, String mode, List<Map<String, JsonNode>> rows, String fallback) {
        // 空结果按输出契约序列化为 null（grep 零命中时的 chunkResults 等）——与"零行"同路回落。
        if (rows == null) {
            return r.compactKnownText(fallback);
        }
        List<ModelChunk> chunks = new ArrayList<>(rows.size());
        for (int idx = 0; idx < rows.size(); idx++) {
            Map<String, JsonNode> row = rows.get(idx);
            String chunkId = SourceProtocol.firstNonEmpty(
                    stringValue(row, "chunkId"), stringValue(row, "faqId"), stringValue(row, "id"));
            String knowledgeId = stringValue(row, "knowledgeId");
            String kbId = SourceProtocol.firstNonEmpty(stringValue(row, "knowledgeBaseId"), stringValue(row, "knowledgeBase"));
            String title = SourceProtocol.firstNonEmpty(stringValue(row, "knowledgeTitle"), stringValue(row, "title"));
            if (chunkId.isEmpty()) {
                continue;
            }
            String chunkType = stringValue(row, "chunkType");
            if (!stringValue(row, "faqId").isEmpty() && chunkType.isEmpty()) {
                chunkType = "faq";
            }
            int chunkIndex = intValue(row, "chunkIndex");
            if (chunkIndex == 0) {
                chunkIndex = intValue(row, "index");
            }
            SourceRegistry.ChunkReference ref = new SourceRegistry.ChunkReference();
            ref.chunkId = chunkId;
            ref.knowledgeId = knowledgeId;
            ref.knowledgeBaseId = kbId;
            ref.documentTitle = title;
            ref.chunkIndex = chunkIndex;
            ref.chunkType = chunkType;
            String chunkHandle = r.registerChunk(ref);
            ModelChunk mc = new ModelChunk();
            mc.handle = chunkHandle;
            mc.docHandle = r.registerDocument(knowledgeId);
            mc.kbHandle = r.registerKnowledgeBase(kbId);
            mc.title = title;
            mc.metadata = stringValue(row, "knowledgeMetadata");
            mc.chunkType = chunkType;
            mc.index = chunkIndex;
            mc.view = viewForRow(row, mode);
            mc.match = SourceProtocol.firstNonEmpty(stringValue(row, "matchSnippet"), stringValue(row, "matched_content"));
            mc.content = stringValue(row, "content");
            mc.question = SourceProtocol.firstNonEmpty(stringValue(row, "faqQuestion"), stringValue(row, "faqStandardQuestion"));
            mc.answers = stringSliceValue(row.get("faqAnswers"));
            List<Map<String, JsonNode>> images = mapsValue(row.get("images"));
            mc.images = images == null ? List.of() : images;
            int totalChunks = intValue(row, "totalChunkCount");
            if (totalChunks == 0) {
                totalChunks = intValue(row, "totalChunks");
            }
            mc.totalChunks = totalChunks;
            mc.inputOrder = idx;
            chunks.add(mc);
        }
        if (chunks.isEmpty()) {
            return r.compactKnownText(fallback);
        }
        return renderKnowledgeChunks(mode, chunks);
    }

    private static String viewForRow(Map<String, JsonNode> row, String mode) {
        if (!stringValue(row, "content").isEmpty()) {
            return "full";
        }
        if ("deep_read".equals(mode)) {
            return "full";
        }
        return "match";
    }

    static String modelKnowledgeChunksOutput(SourceRegistry r, Map<String, Object> data, String fallback) {
        List<Map<String, JsonNode>> rows = mapsValue(data.get("chunks"));
        // chunks 缺失（持久化投影会剥离该键）或为空：与"零行"同路回落，别让渲染 NPE 打死整轮。
        if (rows == null) {
            return r.compactKnownText(fallback);
        }
        String title = stringValue(data, "knowledgeTitle");
        String knowledgeId = stringValue(data, "knowledgeId");
        int docTotal = intValue(data, "totalChunks");
        for (Map<String, JsonNode> row : rows) {
            if (stringValue(row, "knowledgeId").isEmpty()) {
                row.put("knowledgeId", TextNode.valueOf(knowledgeId));
            }
            if (stringValue(row, "knowledgeTitle").isEmpty()) {
                row.put("knowledgeTitle", TextNode.valueOf(title));
            }
            if (docTotal > 0 && intValue(row, "totalChunks") == 0 && intValue(row, "totalChunkCount") == 0) {
                row.put("totalChunks", IntNode.valueOf(docTotal));
            }
        }
        String output = modelKnowledgeOutput(r, "deep_read", rows, fallback);
        if (rows.isEmpty()) {
            return output;
        }
        if (!rows.isEmpty()) {
            if (output.endsWith("</retrieval>")) {
                output = output.substring(0, output.length() - "</retrieval>".length());
            }
            output += ModelPagination.render(data, rows) + "\n</retrieval>";
        }
        return output;
    }

    private static String renderKnowledgeChunks(String mode, List<ModelChunk> chunks) {
        // 可变 doc 分组的局部值对象
        final class DocGroup {
            final String handle;
            final String kbHandle;
            final String title;
            String metadata;
            long totalChunks;
            final int order;
            final List<ModelChunk> groupChunks = new ArrayList<>();

            DocGroup(String handle, String kbHandle, String title, String metadata, int order) {
                this.handle = handle;
                this.kbHandle = kbHandle;
                this.title = title;
                this.metadata = metadata;
                this.order = order;
            }
        }
        Map<String, DocGroup> groupsByKey = new HashMap<>();
        List<DocGroup> groups = new ArrayList<>();
        for (ModelChunk chunk : chunks) {
            String key = chunk.docHandle.isEmpty() ? "chunk:" + chunk.handle : chunk.docHandle;
            DocGroup group = groupsByKey.get(key);
            if (group == null) {
                group = new DocGroup(chunk.docHandle, chunk.kbHandle, chunk.title, chunk.metadata, chunk.inputOrder);
                groupsByKey.put(key, group);
                groups.add(group);
            } else if (group.metadata.isEmpty()) {
                group.metadata = chunk.metadata;
            }
            if (group.totalChunks == 0 && chunk.totalChunks > 0) {
                group.totalChunks = chunk.totalChunks;
            }
            group.groupChunks.add(chunk);
        }
        groups.sort(Comparator.comparingInt(g -> g.order));

        StringBuilder b = new StringBuilder();
        b.append("<retrieval type=\"knowledge\" mode=\"").append(SourceProtocol.escapeAttr(mode)).append("\">\n");
        for (DocGroup group : groups) {
            b.append("  <document");
            if (!group.handle.isEmpty()) {
                b.append(" id=\"").append(SourceProtocol.escapeAttr(group.handle)).append("\"");
            }
            if (!group.kbHandle.isEmpty()) {
                b.append(" kb=\"").append(SourceProtocol.escapeAttr(group.kbHandle)).append("\"");
            }
            if (!group.title.isEmpty()) {
                b.append(" title=\"").append(SourceProtocol.escapeAttr(group.title)).append("\"");
            }
            if (group.totalChunks > 0) {
                b.append(" totalChunks=\"").append(group.totalChunks).append("\"");
            }
            b.append(">\n");
            if (!group.metadata.isEmpty()) {
                b.append("    <metadata>").append(SourceProtocol.escapeText(group.metadata)).append("</metadata>\n");
            }
            for (ModelChunk chunk : group.groupChunks) {
                b.append("    <chunk id=\"").append(chunk.handle).append("\" index=\"").append(chunk.index)
                        .append("\" view=\"").append(chunk.view).append("\"");
                if (!chunk.chunkType.isEmpty()) {
                    b.append(" type=\"").append(SourceProtocol.escapeAttr(chunk.chunkType)).append("\"");
                }
                b.append(">\n");
                if (!chunk.question.isEmpty()) {
                    b.append("      <question>").append(SourceProtocol.escapeText(chunk.question)).append("</question>\n");
                }
                if (!chunk.match.isEmpty()) {
                    b.append("      <match>").append(SourceProtocol.escapeText(chunk.match)).append("</match>\n");
                }
                if (!chunk.content.isEmpty()) {
                    b.append("      <content>").append(SourceProtocol.escapeText(chunk.content)).append("</content>\n");
                }
                for (String answer : chunk.answers) {
                    b.append("      <answer>").append(SourceProtocol.escapeText(answer)).append("</answer>\n");
                }
                for (Map<String, JsonNode> image : chunk.images) {
                    String imageURL = stringValue(image, "url");
                    if (imageURL.isEmpty()) {
                        continue;
                    }
                    String caption = stringValue(image, "caption");
                    b.append("      ![").append(caption).append("](").append(imageURL).append(")\n");
                }
                b.append("    </chunk>\n");
            }
            b.append("  </document>\n");
        }
        b.append("</retrieval>");
        return b.toString();
    }

}
