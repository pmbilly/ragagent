package com.ragagent.auth.apikey.mapper;

import com.ragagent.auth.apikey.domain.TenantAPIKey;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * tenant_api_keys 仓储语句。
 *
 * <p>落库行为清单：</p>
 * <ul>
 *   <li>本表<b>无软删除列</b>：撤销是显式的 {@code revoked_at IS NULL} 条件
 *       （每一条 SQL 都显式写出，不依赖拦截器）。</li>
 *   <li><b>默认排序</b>：两个 List 方法都是 {@code ORDER BY created_at DESC}。</li>
 *   <li><b>时间戳</b>：每条语句显式赋值 created_at/updated_at。</li>
 *   <li><b>加密写入</b>：{@code api_key} 列由仓储层调用
 *       {@code CryptoService.encryptAESGCM} 后再传进来。</li>
 *   <li><b>解密读取</b>：{@code selectByHash} <b>不解密</b>（认证只比对摘要）；
 *       其余读语句都要解密。解密动作在 {@code TenantAPIKeyRepository} 里做。</li>
 *   <li><b>jsonb 列</b>：写路径用 {@code APIKeyRawJsonbTypeHandler}（参数是**已编码文本**，
 *       null 编码为字面量 {@code null}）；读路径用
 *       {@link com.ragagent.auth.apikey.domain.APIKeyStringListTypeHandler}。
 *       SQL 在 {@code resources/mapper/auth/TenantAPIKeyMapper.xml}。</li>
 *   <li><b>租户边界谓词保留</b>：系统管理员跨租户管理通道不经 TenantLine 注入；
 *       这批语句登记为系统维护例外，不能改成只靠上下文。</li>
 * </ul>
 */
@Mapper
public interface TenantAPIKeyMapper {

    /** 占位摘要前缀（迁移 000065 写入 {@code 'migrated-tenant-' || id}）。 */
    String PLACEHOLDER_HASH_PREFIX = "migrated-tenant-";

    /** 按 hash 查找：唯一索引命中，零行 → null（调用方转"未找到"）。 */
    TenantAPIKey selectByHash(@Param("hash") String hash);

    /** 租户边界 + 未撤销 + created_at DESC。 */
    List<TenantAPIKey> listByTenant(@Param("tenantId") long tenantId);

    /** 平台级 + 未撤销 + created_at DESC。 */
    List<TenantAPIKey> listPlatform();

    /** 更新前的复查读：条件比 update 宽（不带 scope_type）。 */
    TenantAPIKey selectByIdForTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /**
     * 新增一条 Key（id 由调用方显式给雪花值；tenant_id 传 null 即平台级 Key）。
     */
    int insert(@Param("id") long id,
               @Param("tenantId") Long tenantId,
               @Param("scopeType") String scopeType,
               @Param("name") String name,
               @Param("keyHash") String keyHash,
               @Param("apiKey") String apiKey,
               @Param("fullAccess") boolean fullAccess,
               @Param("knowledgeBaseIdsJson") String knowledgeBaseIdsJson,
               @Param("capabilitiesJson") String capabilitiesJson,
               @Param("expiresAt") OffsetDateTime expiresAt,
               @Param("createdAt") OffsetDateTime createdAt,
               @Param("updatedAt") OffsetDateTime updatedAt);

    /** 更新：tenant_id 与 scope_type 同时参与条件。 */
    int updateForTenant(@Param("id") long id,
                        @Param("tenantId") long tenantId,
                        @Param("name") String name,
                        @Param("fullAccess") boolean fullAccess,
                        @Param("knowledgeBaseIdsJson") String knowledgeBaseIdsJson,
                        @Param("capabilitiesJson") String capabilitiesJson,
                        @Param("expiresAt") OffsetDateTime expiresAt,
                        @Param("updatedAt") OffsetDateTime updatedAt);

    /** 撤销：租户边界 + 未撤销。 */
    int revokeForTenant(@Param("id") long id,
                        @Param("tenantId") long tenantId,
                        @Param("revokedAt") OffsetDateTime revokedAt,
                        @Param("updatedAt") OffsetDateTime updatedAt);

    /** 撤销平台级 Key：只认平台级作用域。 */
    int revokePlatform(@Param("id") long id,
                       @Param("revokedAt") OffsetDateTime revokedAt,
                       @Param("updatedAt") OffsetDateTime updatedAt);

    /** 更新 key_hash：不带租户条件（刻意如此），只要求未撤销。 */
    int updateKeyHash(@Param("id") long id,
                      @Param("hash") String hash,
                      @Param("updatedAt") OffsetDateTime updatedAt);

    /** 是否存在占位摘要的 Key。 */
    Long selectFirstPlaceholderHashId(@Param("prefix") String prefix);

    /** 占位摘要 Key 列表（调用方需解密后重算摘要）。 */
    List<TenantAPIKey> listByPlaceholderHash(@Param("prefix") String prefix);

    /** 更新最后使用时间：只按 id + 未撤销。 */
    int updateLastUsed(@Param("id") long id,
                       @Param("at") OffsetDateTime at,
                       @Param("updatedAt") OffsetDateTime updatedAt);
}
