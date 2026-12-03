package com.ragagent.session.adapter;

import com.ragagent.customer.api.CustomerSessionErasurePort;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.session.repository.SessionRepository;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link CustomerSessionErasurePort} 的实现：先软删消息、再软删会话（同一事务）。
 *
 * <p>消息必须按会话 id 集合删——先删会话再删消息时，会话行仍在（软删），两条语句顺序
 * 只要在同一事务内即可；这里选择先消息后会话，避免"会话已不可见但消息还挂着"的中间态被读到。</p>
 */
@Component
public class CustomerSessionErasureAdapter implements CustomerSessionErasurePort {

    private final SessionRepository sessionRepository;

    public CustomerSessionErasureAdapter(SessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    @Override
    @Transactional
    public int deleteSessions(long tenantId, String customerId) {
        long cid = IdCodec.required(customerId, "customer_id");
        List<Long> sessionIds = sessionRepository.selectIdsByCustomer(tenantId, cid);
        if (sessionIds.isEmpty()) {
            return 0;
        }
        OffsetDateTime now = OffsetDateTime.now();
        sessionRepository.softDeleteMessagesBySessions(sessionIds, now);
        return sessionRepository.softDeleteByCustomer(tenantId, cid, now);
    }
}
