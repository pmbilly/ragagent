package com.ragagent.session.qa.agent;

import com.ragagent.agenttools.web.WebFetchTool;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.session.repository.SessionRepository;
import com.ragagent.storage.api.ResourceCatalogPort;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * agent 抓取页的完整快照存取。
 *
 * <p>复用资源目录与文件驱动：一个 {@code web://} 地址不授予一般资源访问——每次读
 * 都必须匹配「本租户 + 本 owner + 本会话中一条活跃 assistant 消息」的 web_page
 * 绑定。实现 {@link WebFetchTool.WebPageSource}。</p>
 *
 * <h2>接缝与边界</h2>
 * <p>文件写字节面（本地 provider 的资源行创建）未落地，与 ArtifactCollector 生产装配
 * 共栈——{@link Store} 为其接缝：缺省 null 时 {@link #save} 走保存失败分支
 * （storageError 固定文案），页仍进本轮缓存；
 * {@link #read} 报 "saved web page is no longer available"。
 * 存储面落地后把生产 Store 注入即可，无需改本类。</p>
 *
 * <p>数据访问分属两域：{@code messages/sessions} 属会话域（{@link SessionRepository}），
 * {@code resource_bindings} 属存储域（{@link ResourceCatalogPort#hasBinding}）；
 * 本类不再持有 JDBC 模板，也不再跨域 JOIN 资源绑定表。</p>
 */
public class AgentWebPages implements WebFetchTool.WebPageSource {

    public static final String WEB_PAGE_RELATION = "web_page";
    public static final long MAX_SAVED_WEB_PAGE_BYTES = 8L << 20;

    /**
     * 文件存取面（saveBytes/readFile/deleteFile 三方法）与
     * 资源绑定面。二者任一为 null = 未装配存储写入面（dev 缺省）。
     */
    public interface Store {
        /** 返回 resource:// 引用。 */
        String saveBytes(byte[] data, long tenantId, String name) throws Exception;

        byte[] readFile(String reference) throws Exception;

        void deleteFile(String reference);
    }

    public interface Binding {
        void bind(String reference, String ownerType, long ownerId, String relation) throws Exception;
    }

    private final SessionRepository sessions;
    private final ResourceCatalogPort catalog;
    private final Store store;
    private final Binding binding;
    private final long tenantId;
    private final String ownerId;
    private final String sessionId;
    private final long sessionPk;
    private final long messagePk;

    /** 全参装配（store/binding 为存储写字节面的接缝，dev 可空）。 */
    public AgentWebPages(SessionRepository sessions, ResourceCatalogPort catalog,
            Store store, Binding binding, long tenantId,
            String ownerId, String sessionId, String messageId) {
        this.sessions = sessions;
        this.catalog = catalog;
        this.store = store;
        this.binding = binding;
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.sessionId = sessionId;
        this.sessionPk = IdCodec.required(sessionId, "session_id");
        this.messagePk = IdCodec.required(messageId, "message_id");
    }

    /** assistant 消息在位检查（会话域仓储，fail-closed）。 */
    private boolean assistantMessageExists() {
        return sessions != null
                && sessions.assistantInOwnedSession(sessionPk, tenantId, ownerId, messagePk);
    }

    /** 保存：尺寸守卫 → 消息在位 → 落存储 → resource 绑定 → web:// 地址。 */
    @Override
    public String save(String content) throws Exception {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_SAVED_WEB_PAGE_BYTES) {
            throw new IllegalStateException("web page exceeds the saved-page size limit");
        }
        if (!assistantMessageExists()) {
            throw new IllegalStateException("web page message is unavailable");
        }
        if (store == null) {
            throw new IllegalStateException("web page storage is unavailable");
        }
        String ref = store.saveBytes(data, tenantId, "web-" + UUID.randomUUID() + ".md");
        String handle = parseResourceHandle(ref);
        if (handle == null) {
            store.deleteFile(ref);
            throw new IllegalStateException("web page storage did not return a resource reference");
        }
        try {
            if (binding != null) {
                binding.bind(ref, "message", messagePk, WEB_PAGE_RELATION);
            } else {
                throw new IllegalStateException("resource catalog is unavailable");
            }
        } catch (Exception e) {
            store.deleteFile(ref);
            throw e;
        }
        return "web://" + handle;
    }

    /** 读取：web:// → resource:// 解析 + 租户与绑定双重授权 + 8MB 读限。 */
    @Override
    public byte[] read(String address) throws Exception {
        if (address == null || !address.startsWith("web://")) {
            throw new IllegalStateException("invalid saved web page address");
        }
        String ref = "resource://" + address.substring("web://".length());
        var resource = catalog == null ? null : catalog.resolve(ref).orElse(null);
        if (resource == null || resource.tenantId() != tenantId) {
            throw new IllegalStateException("saved web page is unavailable in this session");
        }
        if (!assistantMessageExists() || !bindingExists(resource.id())) {
            throw new IllegalStateException("saved web page is unavailable in this session");
        }
        if (store == null) {
            throw new IllegalStateException("web page storage is unavailable");
        }
        byte[] data;
        try {
            data = store.readFile(ref);
        } catch (Exception e) {
            throw new IllegalStateException("saved web page is no longer available");
        }
        if (data.length > MAX_SAVED_WEB_PAGE_BYTES) {
            throw new IllegalStateException("saved web page exceeds the read limit");
        }
        return data;
    }

    /** 绑定在位检查（storage 端口读 {@code resource_bindings}）。 */
    private boolean bindingExists(String resourceId) {
        return catalog != null
                && catalog.hasBinding(tenantId, resourceId, "message", messagePk, WEB_PAGE_RELATION);
    }

    /** resource://<handle> → handle，不合式 → 不 ok。 */
    static String parseResourceHandle(String reference) {
        if (reference == null || !reference.startsWith("resource://")) {
            return null;
        }
        String handle = reference.substring("resource://".length());
        if (handle.isEmpty() || handle.contains("/") || handle.contains("?") || handle.contains("#")) {
            return null;
        }
        return handle;
    }

}
