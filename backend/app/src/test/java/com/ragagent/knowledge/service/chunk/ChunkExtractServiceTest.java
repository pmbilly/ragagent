package com.ragagent.knowledge.service.chunk;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.WikiKnowledgeFinalizer;
import com.ragagent.knowledge.api.prompt.ExtractPrompts;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.ExtractChunkPayload;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.GraphNode;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.extract.EntityExtractionAdapter;
import com.ragagent.retrieval.api.GraphData;
import com.ragagent.retrieval.api.NameSpace;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 分块图抽取服务测试（{@code ChunkExtractService.handle} 的四条出口：
 * supersede 跳过 / 知识中止跳过 / 配置闸门跳过 / 正常抽取写图）——依赖用假件，
 * LLM 用返回空图 JSON 的假客户端（编排验证不需要真模型）。
 */
class ChunkExtractServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final long TENANT_ID = 7L;
    private static final long KB_ID = 901L;
    private static final long KNOWLEDGE_ID = 1001L;
    private static final long CHUNK_ID = IdWorker.getId();

    /** 录制式图仓储（写/删记录 + 检索恒空）。 */
    static final class RecordingGraphRepo implements RetrieveGraphRepository {
        final List<NameSpace> addedNamespaces = new ArrayList<>();
        final List<List<GraphData>> addedGraphs = new ArrayList<>();

        @Override
        public void addGraph(NameSpace namespace, List<GraphData> graphs) {
            addedNamespaces.add(namespace);
            addedGraphs.add(graphs);
        }

        @Override
        public void delGraph(List<NameSpace> namespaces) {
        }

        @Override
        public GraphData searchNode(NameSpace namespace, List<String> nodes) {
            return null;
        }
    }

    /** 假聊天客户端：恒返回空图 JSON（{@code []} → parseGraph 得空图）。 */
    static LlmChatClient emptyGraphClient() {
        return new LlmChatClient() {
            @Override
            public ChatResponse chat(List<ChatMessage> messages, ChatOptions options) {
                ChatResponse r = new ChatResponse();
                r.setContent("[]");
                return r;
            }

            @Override
            public ChatStream chatStream(List<ChatMessage> messages,
                                                            ChatOptions options) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getModelName() {
                return "fake";
            }

            @Override
            public String getModelId() {
                return "fake-1";
            }
        };
    }

    private ModelRuntime modelRuntimeAssembler;
    private ChunkRepository chunkRepository;
    private KnowledgeRepository knowledgeRepository;
    private KnowledgeBaseRepository kbRepository;
    private SpanRecorder spanTracker;
    private WikiKnowledgeFinalizer finalizer;
    private RecordingGraphRepo graphRepo;
    private ChunkExtractService service;

    private Chunk chunk;

    @BeforeEach
    void setUp() throws Exception {
        modelRuntimeAssembler = mock(ModelRuntime.class);
        chunkRepository = mock(ChunkRepository.class);
        knowledgeRepository = mock(KnowledgeRepository.class);
        kbRepository = mock(KnowledgeBaseRepository.class);
        spanTracker = mock(SpanRecorder.class);
        finalizer = mock(WikiKnowledgeFinalizer.class);
        graphRepo = new RecordingGraphRepo();

        chunk = new Chunk();
        chunk.setId(CHUNK_ID);
        chunk.setContent("张三在腾讯工作");
        chunk.setKnowledgeBaseId(KB_ID);
        chunk.setKnowledgeId(KNOWLEDGE_ID);

        when(modelRuntimeAssembler.getChatModel("m-1")).thenReturn(emptyGraphClient());
        when(chunkRepository.getChunkById(CHUNK_ID)).thenReturn(chunk);

        service = new ChunkExtractService(modelRuntimeAssembler, chunkRepository, knowledgeRepository,
                kbRepository, spanTracker, graphRepo, finalizer, new ExtractPrompts(),
                new EntityExtractionAdapter());
    }

    private KnowledgeBase kbWithExtractConfig(String json) throws Exception {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setExtractConfig(JSON.readTree(json));
        return kb;
    }

    private static ExtractChunkPayload payload() {
        return new ExtractChunkPayload(TENANT_ID, IdCodec.format(CHUNK_ID), "m-1",
                IdCodec.format(KNOWLEDGE_ID), 3, 0);
    }

    @Test
    @DisplayName("逐文档覆盖：文档关掉抽取时跳过，即便 KB 已启用")
    void documentOverrideDisablesExtract() throws Exception {
        when(kbRepository.findByIdAny(KB_ID))
                .thenReturn(kbWithExtractConfig("{\"enabled\":true,\"tags\":[\"kb-tag\"]}"));
        Knowledge doc = new Knowledge();
        doc.setId(KNOWLEDGE_ID);
        doc.setMetadata(JSON.readTree(
                "{\"processOverrides\":{\"extractConfig\":{\"enabled\":false}}}"));
        when(knowledgeRepository.findByIdAny(KNOWLEDGE_ID)).thenReturn(doc);

        service.handle(payload());

        assertTrue(graphRepo.addedGraphs.isEmpty());
    }

    @Test
    @DisplayName("supersede：在开 span/取数之前返回，且不减计数、不写图")
    void supersededSkipsEverything() {
        when(spanTracker.isAttemptSuperseded(KNOWLEDGE_ID, 3)).thenReturn(true);

        service.handle(payload());

        assertTrue(graphRepo.addedGraphs.isEmpty());
        verify(finalizer, never()).finalizeWikiSubtask(anyString());
        verify(chunkRepository, never()).getChunkById(anyLong());
        verify(spanTracker, never()).lookupStage(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("知识已中止（deleting/cancelled）：记 skipped 返回，仍释放槽位")
    void abortedKnowledgeSkipsButDrains() {
        Knowledge k = new Knowledge();
        k.setId(KNOWLEDGE_ID);
        k.setParseStatus(Knowledge.PARSE_CANCELLED);
        when(knowledgeRepository.findByIdAny(KNOWLEDGE_ID)).thenReturn(k);

        service.handle(payload());

        assertTrue(graphRepo.addedGraphs.isEmpty());
        verify(chunkRepository, never()).getChunkById(anyLong());
        verify(finalizer).finalizeWikiSubtask(IdCodec.format(KNOWLEDGE_ID));
    }

    @Test
    @DisplayName("抽取配置未启用：读块后闸门拦下，仍释放槽位")
    void extractDisabledSkips() throws Exception {
        when(kbRepository.findByIdAny(KB_ID)).thenReturn(kbWithExtractConfig("{\"enabled\":false}"));

        service.handle(payload());

        assertTrue(graphRepo.addedGraphs.isEmpty());
        verify(modelRuntimeAssembler, never()).getChatModel(anyString());
        verify(finalizer).finalizeWikiSubtask(IdCodec.format(KNOWLEDGE_ID));
    }

    @Test
    @DisplayName("正常路径：抽取（空图）→ AddGraph 命名空间 = 块所属 KB/知识 → 释放槽位")
    void happyPathWritesGraph() throws Exception {
        when(kbRepository.findByIdAny(KB_ID)).thenReturn(kbWithExtractConfig(
                "{\"enabled\":true,\"text\":\"示例\",\"nodes\":[{\"name\":\"张三\"}],"
                + "\"relations\":[{\"node1\":\"张三\",\"node2\":\"腾讯\",\"type\":\"works_at\"}],"
                + "\"tags\":[\"人物\"],\"customInstructions\":\"只抽人物\"}"));

        service.handle(payload());

        assertEquals(1, graphRepo.addedGraphs.size());
        assertEquals(IdCodec.format(KB_ID), graphRepo.addedNamespaces.get(0).knowledgeBase());
        assertEquals(IdCodec.format(KNOWLEDGE_ID), graphRepo.addedNamespaces.get(0).knowledge());
        verify(finalizer).finalizeWikiSubtask(IdCodec.format(KNOWLEDGE_ID));
    }

    @Test
    @DisplayName("K5：失败且未到终态 —— 不释放槽位（留给重试的终态释放）")
    void failureWithoutTerminalDoesNotDrain() {
        when(chunkRepository.getChunkById(anyLong())).thenReturn(null);

        assertThatThrownBy(() -> service.handle(payload(), false))
                .isInstanceOf(IllegalStateException.class);

        verify(finalizer, never()).finalizeWikiSubtask(anyString());
    }

    @Test
    @DisplayName("K5：失败且到终态 —— 释放一次（放弃重试后槽位必须归还，否则父知识卡在 finalizing）")
    void terminalFailureDrainsOnce() {
        when(chunkRepository.getChunkById(anyLong())).thenReturn(null);

        assertThatThrownBy(() -> service.handle(payload(), true))
                .isInstanceOf(IllegalStateException.class);

        verify(finalizer, times(1)).finalizeWikiSubtask(IdCodec.format(KNOWLEDGE_ID));
    }

    @Test
    @DisplayName("K5：失败重试链（非终态 → 终态）合计只释放一次槽位")
    void retryChainDrainsExactlyOnce() {
        when(chunkRepository.getChunkById(anyLong())).thenReturn(null);

        assertThatThrownBy(() -> service.handle(payload(), false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.handle(payload(), true))
                .isInstanceOf(IllegalStateException.class);

        verify(finalizer, times(1)).finalizeWikiSubtask(IdCodec.format(KNOWLEDGE_ID));
    }

    @Test
    @DisplayName("模板组装：原描述 + 自定义指令（graph_extraction 标签）+ Tags + 单条 Example")
    void templateAssembly() throws Exception {
        var cfg = JSON.readTree("{\"enabled\":true,\"text\":\"示例文本\",\"tags\":[\"人物\",\"公司\"],"
                + "\"nodes\":[{\"name\":\"张三\"},{\"name\":\"腾讯\"}],"
                + "\"relations\":[{\"node1\":\"张三\",\"node2\":\"腾讯\",\"type\":\"works_at\"}],"
                + "\"customInstructions\":\"只抽人物与公司\"}");

        var template = service.buildTemplate(cfg);

        assertNotNull(template.getDescription());
        assertTrue(template.getDescription().contains("只抽人物与公司"));
        assertEquals(List.of("人物", "公司"), template.getTags());
        assertEquals(1, template.getExamples().size());
        var example = template.getExamples().get(0);
        assertEquals("示例文本", example.getText());
        assertEquals(List.of("张三", "腾讯"),
                example.getNode().stream().map(GraphNode::getName).toList());
        assertEquals("works_at", example.getRelation().get(0).type());
        assertFalse(example.getNode().isEmpty());
    }

    @Test
    @DisplayName("载荷 JSON 入口：坏载荷抛出（队列层据此走重试/死信）")
    void handleJsonRejectsGarbage() {
        // 空载荷可解析（全默认值）；坏 JSON 抛 IllegalArgumentException
        try {
            service.handleJson("{not-json");
            org.junit.jupiter.api.Assertions.fail("应当抛出");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("unmarshal extract chunk payload"));
        }
    }

    @Test
    @DisplayName("Map 记录：空图时 nodes_added/relations_added 均为 0（span 输出契约）")
    void graphOutAccounting() throws Exception {
        when(kbRepository.findByIdAny(KB_ID)).thenReturn(kbWithExtractConfig("{\"enabled\":true}"));
        // 捕获 endSpan 的输出（子 span 存在时才会调用 → 让 lookupStage 返回非空）
        SpanRef parent = new SpanRef();
        when(spanTracker.lookupStage(KNOWLEDGE_ID, 3, "postprocess")).thenReturn(parent);
        List<Map<String, Object>> outputs = new ArrayList<>();
        org.mockito.Mockito.doAnswer(inv -> {
            outputs.add(inv.getArgument(1));
            return null;
        }).when(spanTracker).endSpan(any(), any());
        when(spanTracker.beginSubSpan(any(), anyString(), anyString(), any()))
                .thenReturn(new SpanRef());

        service.handle(payload());

        assertEquals(1, outputs.size());
        assertEquals(0, outputs.get(0).get("nodes_added"));
        assertEquals(0, outputs.get(0).get("relations_added"));
        assertEquals("张三在腾讯工作", outputs.get(0).get("chunk_preview"));
    }
}
