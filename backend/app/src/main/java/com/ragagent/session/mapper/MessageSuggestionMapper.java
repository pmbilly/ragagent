package com.ragagent.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.session.domain.message.MessageSuggestionEvent;
import com.ragagent.session.domain.message.MessageSuggestionSet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 追问建议两张表的 MyBatis-Plus 基础仓储。
 *
 * <p>ON CONFLICT 的方言分叉（PG / H2）保持两条语句；SQL 在
 * {@code resources/mapper/session/MessageSuggestionMapper.xml}，questions jsonb
 * 由参数 TypeHandler 写。</p>
 */
@Mapper
public interface MessageSuggestionMapper extends BaseMapper<MessageSuggestionSet> {

    /** 抢占生成权：1 = 插入成功（抢到）；0 = 已存在。 */
    int insertIfAbsentPostgres(@Param("s") MessageSuggestionSet set);

    /** H2 没有 ON CONFLICT：用等价的条件插入。 */
    int insertIfAbsentOther(@Param("s") MessageSuggestionSet set);

    /** 分析事件插入（调用方显式给 e.id）。 */
    int insertEvent(@Param("e") MessageSuggestionEvent event);
}
