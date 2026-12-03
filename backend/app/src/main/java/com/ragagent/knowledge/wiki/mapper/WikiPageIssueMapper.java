package com.ragagent.knowledge.wiki.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.knowledge.wiki.domain.WikiPageIssue;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * wiki_page_issues 仓储语句。
 *
 * <p>落库隐式行为清单：</p>
 * <ul>
 *   <li><b>软删除</b>：查询显式 {@code deleted_at IS NULL}。</li>
 *   <li><b>排序</b>：{@code listIssues → created_at DESC}。</li>
 *   <li><b>updateIssueStatus</b>：单列更新
 *       （不做存在性检查，不报 not found）。</li>
 * </ul>
 */
@Mapper
public interface WikiPageIssueMapper extends BaseMapper<WikiPageIssue> {

    List<WikiPageIssue> listIssues(@Param("kbId") long kbId,
                                   @Param("slug") String slug,
                                   @Param("status") String status);

    /** 单列更新，无 not-found 语义 */
    int updateIssueStatus(@Param("issueId") long issueId, @Param("status") String status);

    /** 供 service 读取单条（列表查询之外唯一的读取口；保留最小入口） */
    WikiPageIssue selectIssueById(@Param("id") long id);
}
