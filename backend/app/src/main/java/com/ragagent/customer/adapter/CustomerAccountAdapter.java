package com.ragagent.customer.adapter;

import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.customer.service.CustomerAccountService;
import com.ragagent.framework.persistence.IdCodec;
import org.springframework.stereotype.Component;

/**
 * {@link CustomerAccountPort} 的实现：委托领域服务，其他域只见契约。
 */
@Component
public class CustomerAccountAdapter implements CustomerAccountPort {

    private final CustomerAccountService service;

    public CustomerAccountAdapter(CustomerAccountService service) {
        this.service = service;
    }

    @Override
    public String ensure(long tenantId, String subject, String displayName, String avatar) {
        return IdCodec.format(service.ensure(tenantId, subject, displayName, avatar));
    }

    @Override
    public CustomerProfile findProfile(long tenantId, String customerId) {
        return service.findProfile(tenantId, IdCodec.required(customerId, "customerId"));
    }

    @Override
    public boolean isActive(long tenantId, String customerId) {
        return service.isActive(tenantId, IdCodec.required(customerId, "customerId"));
    }
}
