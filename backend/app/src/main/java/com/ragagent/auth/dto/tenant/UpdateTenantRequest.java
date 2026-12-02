package com.ragagent.auth.dto.tenant;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.ragagent.framework.web.CodePointLength;
import com.ragagent.framework.web.StrictStringDeserializer;

/**
 * {@code PUT /api/v1/tenants/{id}} 的请求体。
 *
 * <p>name/description 均可空：null 表示不修改；空 name 由 service 判为非法（保留原业务码）。</p>
 */
public record UpdateTenantRequest(
        @JsonDeserialize(using = StrictStringDeserializer.class)
        @CodePointLength(max = 128) String name,

        @JsonDeserialize(using = StrictStringDeserializer.class)
        @CodePointLength(max = 512) String description) {
}
