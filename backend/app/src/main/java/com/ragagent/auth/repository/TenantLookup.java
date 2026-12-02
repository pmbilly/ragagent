package com.ragagent.auth.repository;
import com.ragagent.auth.dto.tenant.TenantRowView;

/**
 * 租户实体查询端口：按 id 取 {@code com.ragagent.auth.domain.Tenant} 行。
 *
 * <p><b>为什么不在 {@code framework.tenant}</b>：本方法返回<b>实体</b>，而 {@code framework.tenant}
 * 是被 L2（如 {@code retrieval}）依赖的共享词汇层——若把返回实体的方法留在该层，则实体必须跟着上移；
 * 若把实体留在本域而方法仍留在该层，则共享层反向依赖本域（会红）。因此按消费方分层拆开：</p>
 * <ul>
 * <li>{@code framework.tenant.TenantConfigLookup}（L1 安全）：只暴露 {@code JsonNode} 配置与
 * {@code TenantStorageView}，供 L2/L3 共用；</li>
 * <li>本端口（域侧）：返回实体，只允许 <b>L3 业务域</b>（storage / knowledge）使用。</li>
 * </ul>
 *
 * <p>返回类型是 {@code TenantRowView}（对齐 {@code ChunkView} 的做法）——实体留在本域，
 * 视图让消费方无需认识实体。</p>
 */
public interface TenantLookup {

    TenantRowView tenantById(long tenantId);
}
