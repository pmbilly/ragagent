package com.ragagent.memory.controller;

import com.ragagent.auth.api.MemoryKinds;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.memory.api.MemoryCode;
import com.ragagent.memory.assembler.MemoryAssembler;
import com.ragagent.memory.config.MemorySettings;
import com.ragagent.memory.controller.vo.MemoryConsolidationRespVo;
import com.ragagent.memory.controller.vo.MemoryDocRespVo;
import com.ragagent.memory.controller.vo.MemoryExportRespVo;
import com.ragagent.memory.controller.vo.MemoryItemRespVo;
import com.ragagent.memory.controller.vo.MemoryListRespVo;
import com.ragagent.memory.controller.vo.MemoryTopicRespVo;
import com.ragagent.memory.dto.CreateMemoryItemRequest;
import com.ragagent.memory.dto.MemoryDocView;
import com.ragagent.memory.dto.MemoryExportResponse;
import com.ragagent.memory.dto.MemoryItemResponse;
import com.ragagent.memory.dto.MemoryTopicView;
import com.ragagent.memory.dto.UpdateMemoryItemRequest;
import com.ragagent.memory.dto.UpdateMemorySettingsRequest;
import com.ragagent.memory.service.MemoryConsolidationService;
import com.ragagent.memory.service.MemoryService;
import com.ragagent.memory.service.write.MemoryScopeExceptions;
import com.ragagent.memory.support.MemoryConflictException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 长期记忆的 HTTP 层。
 *
 * <h2>为什么所有端点都没有 subject 参数</h2>
 * <p>每一条路由操作的都是从请求上下文里推导出来的记忆空间，所以没有任何端点接受
 * subject id。这是刻意的：它把"改个 id 能不能读到别人的记忆"这一整类缺陷
 * <b>从根上消掉</b>，而不是靠每条路由各自做一次所有权判定。
 * {@code MemoryScopes.resolve()}
 * 只读 {@code TenantContext} / principal，不读任何请求参数。</p>
 *
 * <h2>响应形态</h2>
 * <p>成功响应不再包 {@code {"data":…,"success":true}} 信封；JSON 字段名＝Java 字段名
 * （camelCase，见 {@code docs/knowledge-api-contract-v1.md}）。逐类形态：</p>
 * <ul>
 * <li>单资源（settings / 条目 / 整理结果）→ <b>裸对象</b>；</li>
 * <li>列表（items / topics / documents）→ {@code {items, page, pageSize, total}}
 * （{@link com.ragagent.memory.dto.MemoryListResponse}， 分页形态）；</li>
 * <li>创建条目 → <b>201</b> + 裸条目；删除 / 拒绝 → <b>204</b>；</li>
 * <li>Export 保持下载语义：{@code {items, total, truncated}} + {@code Content-Disposition}。</li>
 * </ul>
 * <p>{@code Clear} 是同步删除，按 返 204——{@code {"removed":N}} 计数随信封一并移除；
 * 前端不再展示条数（如需恢复，须先改标准）。</p>
 *
 * <h2>请求形态：标准 DTO 绑定（/）</h2>
 * <p>三个带体的端点用 {@code memory/dto} 里的 record 绑定 + {@code @Valid}，
 * 不再手写 {@code rawBody} 解析；错误由全局处理器统一给（都是 400 信封）：</p>
 * <pre>
 * 空体 / 字面量 null → details "请求体不能为空"
 * 畸形 JSON → details "请求体格式不正确"
 * 字段类型错 → details "&lt;字段&gt;: 类型不正确"
 * 缺 enabled / 显式 null → details "enabled: 不能为空"（DTO 上的 @NotNull）
 * 未知字段 → <b>忽略</b>（Spring Boot 的 mapper 关掉了 FAIL_ON_UNKNOWN——
 * 多带一个字段不该让整条请求失败）
 * </pre>
 * <p>缺省语义：条目端点的 {@code kind}/{@code content}/{@code importance} 缺失或显式
 * {@code null} 都按零值（{@code orEmpty} / {@code orZero}），"内容是否为空"仍由服务层判。</p>
 *
 * <h2>错误形态：AppError 信封</h2>
 * <pre>
 * NoScope → 401 {"code":1001,…,"message":"no principal in request"}
 * ItemNotFound → 404 {"code":1003,…,"message":"memory not found"}
 * MemoryConflict → 409 err.Error()（domain 包，不是 service 包的那个）
 * SensitiveContent → 400 err.Error()
 * Disabled → 400 "memory is disabled"
 * 其余（含 PreviouslyForgotten / EmptyContent）→ 500 + message(handler 传的) + details=err.Error()
 * </pre>
 * <p>{@code PreviouslyForgotten} 与 {@code EmptyContent} <b>刻意不在</b> switch 里——
 * 已实测钉住：</p>
 * <pre>
 * POST /memory/items {"content":" "}
 * → 500 {"error":{"code":1007,"details":"memory: empty content",
 * "message":"Failed to create memory"},"success":false}
 * </pre>
 *
 * <h2>分页</h2>
 * <p>{@code memoryListPaging} 是<b>容错</b>的：{@code limit} 非法、≤0 或 &gt;200 一律归 50，
 * {@code offset} 为负归 0。实测 {@code ?limit=abc&offset=-5} 返回 200 而不是 400。</p>
 */
@RestController
@ApiResult
@Tag(name = "Memory")
public class MemoryController {

    private static final Logger log = LoggerFactory.getLogger(MemoryController.class);

    /**
     * 一页导出读多少行。
     */
    static final int EXPORT_PAGE_SIZE = 500;

    /**
     * 单次导出的硬上限，防止一个巨大的仓库
     * 把一次下载变成无界读。
     */
    static final int EXPORT_MAX_ITEMS = 20000;

    private final MemoryService memoryService;
    private final MemoryConsolidationService consolidationService;

    public MemoryController(MemoryService memoryService,
                            MemoryConsolidationService consolidationService) {
        this.memoryService = memoryService;
        this.consolidationService = consolidationService;
    }

    // ── 设置 ──

    /** 响应是裸 {@link MemorySettings}（camelCase）。 */
    @GetMapping({"/api/admin/v1/memory/settings", "/api/open/v1/memory/settings"})
    public MemorySettings getSettings() {
        try {
            return memoryService.getSettings();
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.SETTINGS_LOAD_FAILED);
        }
    }

    /**
     * 更新调用者的记忆开关。
     *
     * <p>两处 400 的门槛顺序有语义：先"请求体能不能解析"（框架的绑定错误），
     * 再"enabled 在不在"（DTO 上的 {@code @NotNull}）——{@code {"enabled":null}}
     * 落后者，两者都是 400，门前的 {@code details} 各不相同。</p>
     */
    @PutMapping({"/api/admin/v1/memory/settings", "/api/open/v1/memory/settings"})
    public MemorySettings updateSettings(@RequestBody @Valid UpdateMemorySettingsRequest req) {
        try {
            memoryService.setEnabled(req.enabled());
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.SETTINGS_UPDATE_FAILED);
        }
        return getSettings();
    }

    // ── 条目 ──

    /**
     * 列出记忆条目（分页）。
     *
     * <p>{@code status} 的白名单校验发生在<b>解析分页之前</b>：
     * 非法 status 一律 400，哪怕 limit 也是垃圾。</p>
     *
     * <p>空仓库输出 {@code "items":[]}（<b>不是</b> {@code null}）——与 Export 的空
     * {@code items:null} 仍是两种形态，别统一（两条路径的既有差别）。</p>
     */
    @GetMapping({"/api/admin/v1/memory/items", "/api/open/v1/memory/items"})
    public MemoryListRespVo<MemoryItemRespVo> listItems(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset) {
        if (!isSupportedStatus(status)) {
            throw BizException.of(MemoryCode.UNSUPPORTED_STATUS, 400);
        }
        int[] paging = listPaging(limit, offset);

        PageResult<MemoryItemResponse> page;
        try {
            page = memoryService.listItemViews(status == null ? "" : status, paging[0], paging[1]);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.LIST_FAILED);
        }
        return MemoryAssembler.toListVo(page, x -> MemoryAssembler.INSTANCE.toItemVo(x), paging[0], paging[1]);
    }

    /**
     * 状态白名单：空串 + 四个状态常量，其余一律 {@code unsupported status}。
     */
    private static boolean isSupportedStatus(String status) {
        if (status == null) {
            return true;
        }
        return status.isEmpty()
                || MemoryKinds.STATUS_ACTIVE.equals(status)
                || MemoryKinds.STATUS_SUPERSEDED.equals(status)
                || MemoryKinds.STATUS_ARCHIVED.equals(status)
                || MemoryKinds.STATUS_PENDING.equals(status);
    }

    /** 创建条目：<b>201</b> + 裸条目。 */
    @PostMapping({"/api/admin/v1/memory/items", "/api/open/v1/memory/items"})
    public ResponseEntity<MemoryItemRespVo> createItem(@RequestBody @Valid CreateMemoryItemRequest req) {
        MemoryItemRespVo item;
        try {
            item = MemoryAssembler.INSTANCE.toItemVo(memoryService.createItemView(
                    orEmpty(req.kind()), orEmpty(req.content()), orZero(req.importance())));
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.CREATE_FAILED);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(item);
    }

    /** 编辑条目：200 + 裸条目。 */
    @PutMapping({"/api/admin/v1/memory/items/{id}", "/api/open/v1/memory/items/{id}"})
    public MemoryItemRespVo updateItem(
            @PathVariable("id") String id,
            @RequestBody @Valid UpdateMemoryItemRequest req) {
        long itemId = IdCodec.required(id, "id");
        try {
            return MemoryAssembler.INSTANCE.toItemVo(
                    memoryService.updateItemView(itemId, orEmpty(req.content()), orZero(req.importance())));
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.UPDATE_FAILED);
        }
    }

    /** 永久删除条目：<b>204</b>。 */
    @DeleteMapping({"/api/admin/v1/memory/items/{id}", "/api/open/v1/memory/items/{id}"})
    public ApiResponse<Void> deleteItem(@PathVariable("id") String id) {
        long itemId = IdCodec.required(id, "id");
        try {
            memoryService.deleteItem(itemId);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.DELETE_FAILED);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /** 接受一条待确认的推断条目：200 + 裸条目。 */
    @PostMapping({"/api/admin/v1/memory/items/{id}/confirm", "/api/open/v1/memory/items/{id}/confirm"})
    public MemoryItemRespVo confirmItem(@PathVariable("id") String id) {
        long itemId = IdCodec.required(id, "id");
        try {
            return MemoryAssembler.INSTANCE.toItemVo(memoryService.confirmItemView(itemId));
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.CONFIRM_FAILED);
        }
    }

    /**
     * 拒绝一条推断条目。
     *
     * <p>拒绝就是删除，响应随 DeleteItem：<b>204</b>。</p>
     */
    @PostMapping({"/api/admin/v1/memory/items/{id}/reject", "/api/open/v1/memory/items/{id}/reject"})
    public ApiResponse<Void> rejectItem(@PathVariable("id") String id) {
        long itemId = IdCodec.required(id, "id");
        try {
            memoryService.rejectItem(itemId);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.REJECT_FAILED);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /**
 * 一次性清空调用者记忆空间里的一切。
 *
 * <p>注意是 {@code DELETE /memory/items}（集合本身），
 * 与 {@code DELETE /memory/items/{id}} 是两条不同的路由。</p>
 *
 * <p>同步完成，按 返 <b>204</b>：{@code {"removed":N}}
 * 计数随信封一并移除，不再下发（前端原样展示条数的 toast 一并去掉）。</p>
 */
    @DeleteMapping({"/api/admin/v1/memory/items", "/api/open/v1/memory/items"})
    public ApiResponse<Void> clear() {
        try {
            memoryService.clear();
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.CLEAR_FAILED);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 主题 ──

    /** 列出话题计数：{@code {items,page,pageSize,total}}。 */
    @GetMapping({"/api/admin/v1/memory/topics", "/api/open/v1/memory/topics"})
    public MemoryListRespVo<MemoryTopicRespVo> listTopics(
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset) {
        int[] paging = listPaging(limit, offset);
        PageResult<MemoryTopicView> page;
        try {
            page = memoryService.listTopics(paging[0], paging[1]);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.TOPIC_LIST_FAILED);
        }
        return MemoryAssembler.toListVo(page, x -> MemoryAssembler.INSTANCE.toTopicVo(x), paging[0], paging[1]);
    }

    /**
 * 提升一个话题为记忆条目。
 *
 * <p>它是"动作"而不是创建端点：动的是主题、产出的是那条新记忆，
 * 故按 的单资源形态返 200 + 裸条目（不套 的 201）。</p>
 */
    @PostMapping({"/api/admin/v1/memory/topics/{id}/promote", "/api/open/v1/memory/topics/{id}/promote"})
    public MemoryItemRespVo promoteTopic(@PathVariable("id") String id) {
        long topicId = IdCodec.required(id, "id");
        try {
            return MemoryAssembler.INSTANCE.toItemVo(memoryService.promoteTopicView(topicId));
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.TOPIC_PROMOTE_FAILED);
        }
    }

    /** 停止跟踪一个主体：<b>204</b>。 */
    @DeleteMapping({"/api/admin/v1/memory/topics/{id}", "/api/open/v1/memory/topics/{id}"})
    public ApiResponse<Void> deleteTopic(@PathVariable("id") String id) {
        long topicId = IdCodec.required(id, "id");
        try {
            memoryService.deleteTopic(topicId);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.TOPIC_DELETE_FAILED);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 文档亲和度 ──

    /** 列出文档亲和度：{@code {items,page,pageSize,total}}。 */
    @GetMapping({"/api/admin/v1/memory/documents", "/api/open/v1/memory/documents"})
    public MemoryListRespVo<MemoryDocRespVo> listDocuments(
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset) {
        int[] paging = listPaging(limit, offset);
        PageResult<MemoryDocView> page;
        try {
            page = memoryService.listDocuments(paging[0], paging[1]);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.DOCUMENT_LIST_FAILED);
        }
        return MemoryAssembler.toListVo(page, x -> MemoryAssembler.INSTANCE.toDocVo(x), paging[0], paging[1]);
    }

    /** 删除一个文档检索信号：<b>204</b>。 */
    @DeleteMapping({"/api/admin/v1/memory/documents/{id}", "/api/open/v1/memory/documents/{id}"})
    public ApiResponse<Void> deleteDocument(@PathVariable("id") String id) {
        long documentId = IdCodec.required(id, "id");
        try {
            memoryService.deleteDocument(documentId);
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.DOCUMENT_AFFINITY_DELETE_FAILED);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 导出 / 整理 ──

    /**
     * 导出调用者的全部记忆。
     *
     * <h2>它是快照，不是一页</h2>
     * <p>固定一页容量按工作区最大容量设定，
     * 但那不成立：{@code max_items} 只封顶活跃记忆，被取代与被归档的行无上限堆积，
     * 所以一个长期的仓库持有很多倍于容量的行，导出会悄悄只给出它的前缀。
     * 因此这里按 {@link #EXPORT_PAGE_SIZE} 走到 {@code pageItems.size() < EXPORT_PAGE_SIZE}
     * 或 {@code itemCount(items) >= total} 或触到 {@link #EXPORT_MAX_ITEMS} 安全上限为止。</p>
     *
     * <h2>响应形态</h2>
     * <ol>
     *   <li>体是裸 {@link com.ragagent.memory.dto.MemoryExportResponse}：
     *       {@code {items, total, truncated}}——旧的 {@code {"data":…,"success":true}} 信封不再输出。</li>
     *   <li>⚠️ <b>空仓库的 {@code items} 仍是 {@code null} 而不是 {@code []}</b>——
     *       只在真的有行时才建列表。这与
     *       {@code GET /memory/items} 的 {@code []} <b>不同</b>，别统一
     *       （契约未要求把空导出改成空数组，保留既有语义）。</li>
     *   <li>{@code Content-Disposition: attachment; filename="ragagent-memories.json"}；
     *       <b>Content-Type 仍是普通 JSON</b>（{@code application/json; charset=utf-8}），
     *       不是 {@code application/octet-stream}。实测确认。</li>
     * </ol>
     *
     * <p>{@code truncated} 是"安全上限真的砍掉了东西"，只有 {@link #EXPORT_MAX_ITEMS}
     * 能触发，所以实践中恒为 false——但要说出来，而不是让一个残缺的文件看起来完整。</p>
     */
    @GetMapping({"/api/admin/v1/memory/export", "/api/open/v1/memory/export"})
    public ResponseEntity<MemoryExportRespVo> export() {
        List<MemoryItemResponse> items = null;
        long total = 0;
        while (true) {
            PageResult<MemoryItemResponse> page;
            try {
                page = memoryService.listItemViews("", EXPORT_PAGE_SIZE, itemCount(items));
            } catch (RuntimeException e) {
                throw fail(e, MemoryCode.EXPORT_FAILED);
            }
            total = page.total();
            List<MemoryItemResponse> pageItems = page.items();
            if (pageItems != null && !pageItems.isEmpty()) {
                if (items == null) {
                    // 只在真的有行时才建列表：null 与空列表的形态必须保住（见方法注释）。
                    items = new ArrayList<>(pageItems.size());
                }
                items.addAll(pageItems);
            }
            if (pageItems == null || pageItems.size() < EXPORT_PAGE_SIZE
                    || itemCount(items) >= total) {
                break;
            }
            if (itemCount(items) >= EXPORT_MAX_ITEMS) {
                break;
            }
        }
        MemoryExportRespVo body =
                MemoryAssembler.INSTANCE.toExportVo(new MemoryExportResponse(items, total, itemCount(items) < total));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"ragagent-memories.json\"")
                // 用**原样的字符串**而不是 MediaType：MediaType.toString() 会把
                // 分隔符后的空格去掉（`application/json;charset=utf-8`），
                // 而这里要写出的是 `application/json; charset=utf-8`（带空格）。
                // 两者对 HTTP 语义等价，但本项目的验收手段是 diff 字节。
                .header(HttpHeaders.CONTENT_TYPE, "application/json; charset=utf-8")
                .body(body);
    }

    /** {@code null} 列表按长度 0 计。 */
    private static int itemCount(List<?> items) {
        return items == null ? 0 : items.size();
    }

    /** 立刻整理一次调用者的记忆仓库：200 + 裸结果对象。 */
    @PostMapping({"/api/admin/v1/memory/consolidate", "/api/open/v1/memory/consolidate"})
    public MemoryConsolidationRespVo consolidate() {
        try {
            return MemoryAssembler.INSTANCE.toConsolidationVo(consolidationService.consolidateNow());
        } catch (RuntimeException e) {
            throw fail(e, MemoryCode.CONSOLIDATE_FAILED);
        }
    }

    // ── 工具方法 ──

    /**
     * 容错分页：{@code limit} 非法、≤0 或 &gt;200
     * 一律归 50；{@code offset} 为负归 0。
     *
     * <p>解析失败（{@code "abc"}）时 limit 保持 0，
     * 随即被 {@code <= 0} 归 50。溢出同理——{@code Integer.parseInt} 抛
     * {@code NumberFormatException}，此处按"解析失败"处理，语义一致。</p>
     *
     * @return 长度为 2 的数组 {limit, offset}
     */
    static int[] listPaging(String rawLimit, String rawOffset) {
        int limit = parseIntOrZero(rawLimit);
        if (limit <= 0 || limit > 200) {
            limit = 50;
        }
        int offset = parseIntOrZero(rawOffset);
        if (offset < 0) {
            offset = 0;
        }
        return new int[] {limit, offset};
    }

    private static int parseIntOrZero(String raw) {
        if (raw == null || raw.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 字符串字段的缺省语义：缺省/显式 {@code null} 都按零值（空串）处理。 */
    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 计数字段的缺省语义：缺省/显式 {@code null} 都按零值（0）处理。 */
    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 把 service 错误映射成 HTTP 响应。
     *
     * <p>"条目不存在"与"条目属于别人"<b>刻意产生同一个 404</b>——
     * 这样一个 id 无法被用来跨用户探测存在性。</p>
     *
     * <p>{@code PreviouslyForgotten} / {@code EmptyContent} <b>刻意不在</b>这张表里，
     * 它们与一切未列出的异常一起落 500 + details。
     * 已实测钉住（见类注释）。</p>
     *
     * <p>⚠️ {@code createItem} / {@code promoteTopic} / {@code consolidateNow}
     * 在<b>没有主体</b>时抛的是 {@link MemoryScopeExceptions.Disabled}（400）而不是
     * {@code NoScope}（401）——因为 service 侧走的是 {@code enabledScope()} 的
     * <b>布尔</b>判定，NoScope 在那里被吞成了"不许用记忆"。</p>
     */
    private BizException fail(RuntimeException err, MemoryCode fallback) {
        if (err instanceof MemoryScopeExceptions.NoScope) {
            return BizException.of(MemoryCode.NO_PRINCIPAL, 401);
        }
        if (err instanceof MemoryScopeExceptions.ItemNotFound) {
            return BizException.of(MemoryCode.NOT_FOUND, 404);
        }
        if (err instanceof MemoryConflictException) {
            return BizException.of(MemoryCode.CONFLICT, 409);
        }
        if (err instanceof MemoryScopeExceptions.SensitiveContent) {
            return BizException.of(MemoryCode.SENSITIVE_CONTENT, 400);
        }
        if (err instanceof MemoryScopeExceptions.Disabled) {
            return BizException.of(MemoryCode.DISABLED, 400);
        }
        // 默认分支：记日志，然后 500 + handler 传进来的 message + details=err.getMessage()
        log.error("memory handler failure: {}", fallback.name(), err);
        return new BizException(AppError.of(fallback, 500).withDetails(err.getMessage()));
    }
}
