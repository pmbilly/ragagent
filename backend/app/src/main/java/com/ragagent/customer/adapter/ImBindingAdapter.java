package com.ragagent.customer.adapter;

import com.ragagent.customer.api.ImBindingPort;
import com.ragagent.customer.service.ImBindingService;
import org.springframework.stereotype.Component;

/**
 * {@link ImBindingPort} 的实现：委托领域服务，渠道域只见契约。
 */
@Component
public class ImBindingAdapter implements ImBindingPort {

    private final ImBindingService service;

    public ImBindingAdapter(ImBindingService service) {
        this.service = service;
    }

    @Override
    public String resolveCustomerId(long tenantId, String platform, String openId) {
        return service.resolveCustomerId(tenantId, platform, openId);
    }

    @Override
    public BindResult bind(long tenantId, String platform, String openId, String code) {
        return service.bind(tenantId, platform, openId, code);
    }

    @Override
    public IssuedCode issueCode(long tenantId, long customerId) {
        return service.issueCode(tenantId, customerId);
    }

    @Override
    public void unbind(long tenantId, long customerId, String platform, String openId) {
        service.unbind(tenantId, customerId, platform, openId);
    }
}
