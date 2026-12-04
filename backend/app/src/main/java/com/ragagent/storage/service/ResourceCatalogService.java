package com.ragagent.storage.service;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.Hashes;
import com.ragagent.storage.api.StorageReferenceProvider;
import com.ragagent.storage.domain.StoredResource;
import com.ragagent.storage.fileserve.StoragePaths;
import com.ragagent.storage.provider.StorageProviders;
import com.ragagent.storage.repository.ResourceRepository;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 资源注册表领域服务：resource:// 手柄的解析/授权与注册/绑定/软删。
 *
 * <h2>/r/ 能力 URL 的令牌两态</h2>
 * <ul>
 *   <li><b>派生令牌</b>：SYSTEM_AES_KEY 在位时优先——token = 前 16 字节 HMAC 的
 *       base64url，输入 {@code "resource_grant:v1:<resourceID>:<窗口起点>"}；窗口 = TTL/2，
 *       行存的是 SHA-256(token) 哈希，明文不可从库里还原。授权完全在行上
 *       （撤销/过期后同一 token 立即失效）。</li>
 *   <li><b>随机令牌</b>：key 不在位时的回落（每请求一枚）。</li>
 * </ul>
 */
@Service
public class ResourceCatalogService {

    private static final java.time.Duration DEFAULT_GRANT_TTL = java.time.Duration.ofHours(2);

    private final ResourceRepository repo;
    private final StorageReferenceProvider storageReferences;

    /**
     * 运行时装配：知识文档/知识库的存活与归属校验走 knowledge 域端口，
     * storage 不再 JOIN {@code knowledges}/{@code knowledge_bases}。
     */
    @Autowired
    public ResourceCatalogService(ResourceRepository repo,
            StorageReferenceProvider storageReferences) {
        this.repo = repo;
        this.storageReferences = storageReferences;
    }

    /** 纯单元测试（不触碰 KB 绑定检查）的便捷构造。 */
    public ResourceCatalogService(ResourceRepository repo) {
        this(repo, null);
    }

    /** 位置哈希：SHA-256 hex。 */
    public static String locationHash(String path) {
        return Hashes.sha256Hex(path);
    }

    /** 非 resource:// 引用 → empty；缺失/已删 → empty。 */
    public Optional<StoredResource> resolve(String reference) {
        String handle = StoragePaths.parseResourcePath(reference);
        if (handle == null) {
            return Optional.empty();
        }
        Optional<StoredResource> resource = repo.getByHandle(handle);
        return resource;
    }

    /**
     * 非 resource:// 的值原样返回、resource 为空、无错误；resource:// 解析失败
     * （缺行/已删/引用非法）→ error=true（文件路由折成 404）。
     */
    public record ResolvedPath(String physicalPath, StoredResource resource, boolean error) {
    }

    public ResolvedPath resolvePath(String value) {
        if (!StoragePaths.isResourcePath(value)) {
            return new ResolvedPath(value, null, false);
        }
        Optional<StoredResource> resource = resolve(value);
        if (resource.isEmpty()) {
            return new ResolvedPath("", null, true);
        }
        return new ResolvedPath(resource.get().getPhysicalPath(), resource.get(), false);
    }

    /**
     * token → 存活资源；任何一步落空 → empty。
     *
     * <p>{@code /r/{token}} 无鉴权，令牌自证：查令牌与资源都必须跨租户，
     * 租户由资源行自身决定（调用方随后按 {@code resource.getTenantId()} 取存储配置）。</p>
     */
    public Optional<StoredResource> resolveAccessGrant(String token) {
        String trimmed = token == null ? "" : token.trim();
        Optional<Long> resourceId =
                repo.getValidGrantResourceId(locationHash(trimmed), OffsetDateTime.now(ZoneOffset.UTC));
        if (resourceId.isEmpty()) {
            return Optional.empty();
        }
        return repo.getById(resourceId.get());
    }

    /**
     * opportunistic 清理过期行 → 优先复用派生
     * 令牌 → 回落随机令牌。供 {@code GetFileURL} 的 resource:// + APP_EXTERNAL_URL
     * 分支（dev 未设该 env 时不可达，属部署态）。
     */
    public Optional<String> createAccessGrant(String reference, java.time.Duration ttl) {
        Optional<StoredResource> resource = resolve(reference);
        if (resource.isEmpty()) {
            // local:// 等规范化路径不是 resource 手柄：按物理路径回查，
            // 否则能力链接签不出来，IM 里的图片只能退化成文件名。
            resource = repo.getByPhysicalPath(reference == null ? "" : reference.trim());
        }
        if (resource.isEmpty()) {
            return Optional.empty();
        }
        java.time.Duration effective = ttl == null || ttl.isNegative() || ttl.isZero()
                ? DEFAULT_GRANT_TTL : ttl;
        repo.deleteExpiredGrants(OffsetDateTime.now(ZoneOffset.UTC));

        long tenantId = resource.get().getTenantId();
        Optional<String> derived = reuseOrCreateDerivedGrant(resource.get().getId(), tenantId, effective);
        if (derived.isPresent()) {
            return derived;
        }
        for (int attempt = 0; attempt < 4; attempt++) {
            String token = randomToken();
            try {
                repo.createGrant(locationHash(token), resource.get().getId(),
                        "read", OffsetDateTime.now(ZoneOffset.UTC).plus(effective), tenantId);
                return Optional.of(token);
            } catch (RuntimeException e) {
                if (!isUniqueViolation(e)) {
                    throw e;
                }
            }
        }
        return Optional.empty();
    }

    /** 复用同窗口已存在的派生令牌；无则按派生值新建。 */
    private Optional<String> reuseOrCreateDerivedGrant(long resourceId, long tenantId,
                                                       java.time.Duration ttl) {
        DerivedToken derived = derivedGrantToken(resourceId, ttl);
        if (derived == null) {
            return Optional.empty();
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Optional<Long> existing = repo.getValidGrantResourceId(derived.tokenHash(), now);
        if (existing.isPresent()) {
            if (existing.get() != resourceId) {
                return Optional.empty(); // 跨资源哈希碰撞（实际不可能）→ 回落随机
            }
            return Optional.of(derived.token());
        }
        try {
            repo.createGrant(derived.tokenHash(), resourceId,
                    "read", derived.expiresAt(), tenantId);
            return Optional.of(derived.token());
        } catch (RuntimeException e) {
            if (!isUniqueViolation(e)) {
                throw e;
            }
            Optional<Long> winner = repo.getValidGrantResourceId(derived.tokenHash(), now);
            if (winner.isPresent() && winner.get() == resourceId) {
                return Optional.of(derived.token());
            }
            return Optional.empty();
        }
    }

    private record DerivedToken(String token, String tokenHash, OffsetDateTime expiresAt) {
    }

    /**
     * 窗口 = TTL/2；token = base64url_nopad(
     * HMAC-SHA256(key, "resource_grant:v1:<id>:<windowStart>")[:16])。key 不在位
     * → null（调用方回落随机令牌）。
     *
     * <p>⚠️ 窗口起点以<b>公元 1 年 1 月 1 日（零值锚点）</b>向下取整到窗口倍数，
     * 不是 Unix 纪元。零值时间距纪元 62135596800 秒，先换算再对齐
     * （与既有行派生同一 token 的前提）。</p>
     */
    private static DerivedToken derivedGrantToken(long resourceId, java.time.Duration ttl) {
        byte[] key = StoragePaths.systemHmacKey();
        java.time.Duration window = ttl.dividedBy(2);
        if (key == null || window.isZero() || window.isNegative()) {
            return null;
        }
        long windowSeconds = window.toSeconds();
        long year1ToEpochSeconds = 62135596800L;
        long sinceZero = OffsetDateTime.now(ZoneOffset.UTC).toEpochSecond() + year1ToEpochSeconds;
        long truncated = sinceZero - (sinceZero % windowSeconds);
        long windowStartEpoch = truncated - year1ToEpochSeconds;
        OffsetDateTime windowStart = OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(windowStartEpoch), ZoneOffset.UTC);
        String payload = "resource_grant:v1:" + resourceId + ":" + windowStartEpoch;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] sum = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            byte[] first16 = new byte[16];
            System.arraycopy(sum, 0, first16, 0, 16);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(first16);
            return new DerivedToken(token, locationHash(token), windowStart.plus(ttl));
        } catch (Exception e) {
            throw new IllegalStateException("hmac-sha256 unavailable", e);
        }
    }

    /** 16 随机字节 base64url_nopad（22 字符）。 */
    static String randomToken() {
        byte[] buf = new byte[16];
        new java.security.SecureRandom().nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private static boolean isUniqueViolation(RuntimeException e) {
        String msg = String.valueOf(e.getMessage()).toLowerCase();
        return msg.contains("duplicate") || msg.contains("unique constraint") || msg.contains("unique index");
    }

    /** 先解析引用（别名兜底）再查绑定；知识文档/知识库归属经 knowledge 端口校验。 */
    public boolean isReferencedByKnowledgeBase(long tenantId, long kbId, String reference) {
        ResolvedPath resolved = resolvePath(reference);
        if (resolved.error()) {
            return false;
        }
        String physical = resolved.physicalPath();
        StoredResource resource = resolved.resource();
        if (resource == null) {
            resource = repo.getByTenantLocation(tenantId, locationHash(physical)).orElse(null);
        }
        if (resource == null || resource.getTenantId() != tenantId) {
            return false;
        }
        if (storageReferences == null) {
            return false;
        }
        List<Long> ownerIds = repo.findKnowledgeOwnerIds(tenantId, resource.getId());
        return storageReferences.isReferencedByKnowledgeBase(tenantId, kbId, ownerIds);
    }

    /** 消息文件绑定的权威来源：KB 绑定 + 消息 artifact 绑定。 */
    public record MessageFileBindings(java.util.List<Long> knowledgeBaseIds, boolean messageArtifact) {
    }

    /**
     * 先解析别名（resolvePath → GetByTenantLocation 兜底），资源不存在或租户不符 →
     * 空结果（不是错误）；命中才读权威绑定。
     */
    public MessageFileBindings getMessageFileBindings(long tenantId, String reference, long messageId) {
        ResolvedPath resolved = resolvePath(reference);
        if (resolved.error()) {
            return new MessageFileBindings(java.util.List.of(), false);
        }
        StoredResource resource = resolved.resource();
        if (resource == null) {
            resource = repo.getByTenantLocation(tenantId, locationHash(resolved.physicalPath())).orElse(null);
        }
        if (resource == null || resource.getTenantId() != tenantId) {
            return new MessageFileBindings(java.util.List.of(), false);
        }
        List<Long> knowledgeBaseIds = storageReferences == null ? List.of()
                : storageReferences.knowledgeBaseIdsForBinding(tenantId,
                        repo.findKnowledgeOwnerIds(tenantId, resource.getId()));
        return new MessageFileBindings(
                knowledgeBaseIds,
                repo.hasMessageArtifactBinding(tenantId, resource.getId(), messageId));
    }

    /** 绑定存在性（storage 属主表；会话域的 web_page 等绑定检查经端口调用）。 */
    public boolean hasBinding(long tenantId, String resourceId, String ownerType, long ownerId,
            String relation) {
        if (resourceId == null || resourceId.isBlank()) {
            return false;
        }
        long id;
        try {
            id = IdCodec.required(resourceId, "resource_id");
        } catch (RuntimeException e) {
            return false;
        }
        return repo.hasBinding(tenantId, id, ownerType, ownerId, relation);
    }

    // ── 注册/绑定写面（Register/Bind/MarkDeleted）───────────────────────────

    /** 注册元数据。 */
    public record ResourceRegistration(String kind, String mimeType, String originalName,
            long size, String contentHash, boolean temporary) {
    }

    /** storage://<backendID>/<providerPath> 的拆分。 */
    record BackendScopedPath(String backendId, String providerPath) {
    }

    static BackendScopedPath parseStorageBackendPath(String path) {
        final String scheme = "storage://";
        if (path == null || !path.startsWith(scheme)) {
            return null;
        }
        String rest = path.substring(scheme.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) {
            return null;
        }
        return new BackendScopedPath(rest.substring(0, slash), rest.substring(slash + 1));
    }

    /** provider:// 前缀提取，未知 → ""。 */
    static String parseProviderScheme(String filePath) {
        BackendScopedPath scoped = parseStorageBackendPath(filePath);
        if (scoped != null) {
            filePath = scoped.providerPath();
        }
        for (String provider : StorageProviders.schemeKeys()) {
            if (filePath.startsWith(provider + "://")) {
                return provider;
            }
        }
        return "";
    }

    /** 16 随机字节的 base64url（无填充）。 */
    private static String randomResourceToken() {
        byte[] buf = new byte[16];
        java.security.SecureRandom random = new java.security.SecureRandom();
        random.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /**
     * 物理路径注册为稳定 resource:// 手柄。
     * 同 (tenant, location_hash) 已注册 → 复用既有手柄；handle 撞 unique 重试 4 次。
     */
    public String register(long tenantId, String physicalPath, ResourceRegistration meta) {
        physicalPath = physicalPath == null ? "" : physicalPath.trim();
        if (tenantId == 0 || physicalPath.isEmpty()) {
            throw new IllegalArgumentException("resource registration requires tenant and physical path");
        }
        if (StoragePaths.isResourcePath(physicalPath)) {
            return physicalPath;
        }
        String hash = locationHash(physicalPath);
        Optional<StoredResource> existing = repo.getByTenantLocation(tenantId, hash);
        if (existing.isPresent()) {
            return StoragePaths.buildResourcePath(existing.get().getHandle());
        }
        BackendScopedPath scoped = parseStorageBackendPath(physicalPath);
        String providerPath = scoped == null ? physicalPath : scoped.providerPath();
        String provider = parseProviderScheme(providerPath);
        if (provider.isEmpty()) {
            throw new IllegalArgumentException("resource physical path has unsupported provider scheme");
        }
        String lifecycle = meta != null && meta.temporary()
                ? StoredResource.LIFECYCLE_TEMPORARY : StoredResource.LIFECYCLE_PERSISTENT;
        for (int attempt = 0; attempt < 4; attempt++) {
            StoredResource resource = new StoredResource();
            resource.setHandle(randomResourceToken());
            resource.setTenantId(tenantId);
            resource.setStorageBackendId(scoped == null ? null : Long.valueOf(scoped.backendId()));
            resource.setProvider(provider);
            resource.setPhysicalPath(physicalPath);
            resource.setLocationHash(hash);
            resource.setKind(meta == null || meta.kind() == null ? "file" : meta.kind());
            resource.setMimeType(meta == null || meta.mimeType() == null ? "" : meta.mimeType());
            resource.setOriginalName(meta == null || meta.originalName() == null ? "" : meta.originalName());
            resource.setSize(meta == null ? 0 : meta.size());
            resource.setContentHash(meta == null || meta.contentHash() == null ? "" : meta.contentHash());
            resource.setLifecycle(lifecycle);
            try {
                repo.createResource(resource);
                return StoragePaths.buildResourcePath(resource.getHandle());
            } catch (RuntimeException e) {
                String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
                if (!msg.contains("unique") && !msg.contains("duplicate") && !msg.contains("conflict")) {
                    throw e;
                }
                Optional<StoredResource> raced = repo.getByTenantLocation(tenantId, hash);
                if (raced.isPresent()) {
                    return StoragePaths.buildResourcePath(raced.get().getHandle());
                }
            }
        }
        throw new IllegalStateException("failed to allocate unique resource handle");
    }

    /** 解析 → owner 校验 → 绑定行。 */
    public void bind(String reference, String ownerType, long ownerId, String relation) {
        StoredResource resource = resolve(reference).orElse(null);
        if (resource == null) {
            throw new IllegalArgumentException("resource not found: " + reference);
        }
        if (ownerType == null || ownerType.isBlank() || ownerId <= 0) {
            throw new IllegalArgumentException("resource binding requires owner type and id");
        }
        String rel = relation == null || relation.isEmpty() ? "attachment" : relation;
        repo.createBinding(resource.getId(), resource.getTenantId(), ownerType, ownerId, rel);
    }

    /** 按物理路径软删资源行（未注册/已删 → 静默忽略）。 */
    public void markDeletedByLocation(long tenantId, String physicalPath) {
        if (tenantId == 0 || physicalPath == null || physicalPath.isEmpty()) {
            return;
        }
        repo.getByTenantLocation(tenantId, locationHash(physicalPath))
                .ifPresent(resource -> repo.markDeleted(resource.getId()));
    }

    /** 解析后软删资源行。 */
    public void markDeleted(String reference) {
        StoredResource resource = resolve(reference).orElse(null);
        if (resource == null) {
            throw new IllegalArgumentException("resource not found: " + reference);
        }
        repo.markDeleted(resource.getId());
    }
}
