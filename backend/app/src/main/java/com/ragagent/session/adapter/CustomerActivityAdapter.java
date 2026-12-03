package com.ragagent.session.adapter;

import com.ragagent.customer.api.CustomerActivityPort;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.session.mapper.CustomerActivityRow;
import com.ragagent.session.repository.SessionRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link CustomerActivityPort} 的实现：一条聚合 SQL 取一页客户的会话/消息统计。
 */
@Component
public class CustomerActivityAdapter implements CustomerActivityPort {

    private final SessionRepository sessionRepository;

    public CustomerActivityAdapter(SessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    @Override
    public Map<String, Activity> activities(long tenantId, List<String> customerIds) {
        Map<String, Activity> out = new HashMap<>();
        if (customerIds == null || customerIds.isEmpty()) {
            return out;
        }
        for (CustomerActivityRow row : sessionRepository.selectActivityByCustomers(tenantId,
                customerIds.stream().map(raw -> IdCodec.required(raw, "customer_id")).toList())) {
            out.put(IdCodec.format(row.getCustomerId()), new Activity(
                    row.getSessionCount(), row.getMessageCount(), row.getLastActiveAt()));
        }
        return out;
    }
}
