package com.ragagent.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.session.domain.BucketUsage;
import com.ragagent.session.domain.TokenUsageBucket;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * Token 用量桶存储（A 类租户表：SQL 不手写 tenant_id，TenantLine 注入 + RLS 兜底）。
 */
@Mapper
public interface TokenUsageBucketMapper extends BaseMapper<TokenUsageBucket> {

    /** 原子累加：返回 1 = 桶已存在并已加上；0 = 桶尚不存在。 */
    int addToBucket(@Param("subjectKey") String subjectKey, @Param("customerId") Long customerId,
                    @Param("kind") String kind, @Param("start") OffsetDateTime start,
                    @Param("prompt") long prompt, @Param("completion") long completion,
                    @Param("total") long total, @Param("now") OffsetDateTime now);

    /** 窗口内累加值（subject_key='' 即租户汇总）。 */
    BucketUsage usageSince(@Param("subjectKey") String subjectKey, @Param("kind") String kind,
                           @Param("since") OffsetDateTime since);
}
