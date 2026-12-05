package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * IM 账号（租户 + 平台 + openid）与客户档案的绑定：命中后 IM 记忆主体升级为
 * {@code customer:<customerId>}，与 widget/console 客户态共用一份记忆。
 *
 * <p>A 类租户表：租户由 TenantLine/RLS 限定；解绑走软删，唯一索引只覆盖未软删行。</p>
 */
@TableName("im_customer_bindings")
public class ImCustomerBinding {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String platform;

    private String openid;

    private Long customerId;

    private OffsetDateTime boundAt;

    private OffsetDateTime deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getPlatform() {
        return platform;
    }

    public void setPlatform(String platform) {
        this.platform = platform;
    }

    public String getOpenid() {
        return openid;
    }

    public void setOpenid(String openid) {
        this.openid = openid;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public void setCustomerId(Long customerId) {
        this.customerId = customerId;
    }

    public OffsetDateTime getBoundAt() {
        return boundAt;
    }

    public void setBoundAt(OffsetDateTime boundAt) {
        this.boundAt = boundAt;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(OffsetDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
