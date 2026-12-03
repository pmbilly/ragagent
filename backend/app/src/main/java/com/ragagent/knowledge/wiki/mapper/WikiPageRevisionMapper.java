package com.ragagent.knowledge.wiki.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.knowledge.wiki.domain.page.WikiPageRevision;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * wiki_page_revisions 仓储语句。
 *
 * <p>落库隐式行为清单：</p>
 * <ul>
 *   <li><b>无软删除</b>：本表没有 deleted_at 列，删除都是硬删。</li>
 *   <li><b>列表投影</b>：{@link #listRevisions} 刻意不 SELECT content
 *       （见 XML 片段 {@code listColumns}）。</li>
 *   <li><b>ON CONFLICT DO NOTHING</b>：让"同 (page_id, version) 已存在"成为静默 no-op。
 *       PG 原生支持；非 PG 方言（H2）退化为 {@code MERGE INTO ... KEY (page_id, version)}——
 *       重复时的净效果相同（历史里只留一份），因为并发写者写的是<b>同一份</b>快照。</li>
 * </ul>
 */
@Mapper
public interface WikiPageRevisionMapper extends BaseMapper<WikiPageRevision> {

    WikiPageRevision selectRevision(@Param("kbId") long kbId,
                                    @Param("pageId") long pageId,
                                    @Param("version") int version);

    /**
     * 插入已被取代的版本快照，重复的 (page_id, version) 是静默 no-op。
     */
    int insertSnapshotDoNothing(@Param("rev") WikiPageRevision rev,
                                @Param("postgres") boolean postgres);

    /** 修订总数（配合 {@link #listRevisions}） */
    long countRevisions(@Param("kbId") long kbId, @Param("pageId") long pageId);

    /** 修订列表：最新在前，content 省略 */
    List<WikiPageRevision> listRevisions(@Param("kbId") long kbId,
                                         @Param("pageId") long pageId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    /** 软上限分支：只删可剪枝来源的旧快照 */
    int pruneBySources(@Param("pageId") long pageId,
                       @Param("keepFromVersion") int keepFromVersion,
                       @Param("prunableSources") List<String> prunableSources);

    /** 硬上限分支：无视作者 */
    int pruneBelowVersion(@Param("pageId") long pageId,
                          @Param("hardKeepFromVersion") int hardKeepFromVersion);

    /**
     * 硬删整页快照历史。
     *
     * <p>页面本身是软删，但软删后的页面在任何读路径上都不可达，其快照就是死重量——
     * 而它们是 wiki 里最占空间的行。page_id 为空时由 repository 短路，
     * 避免变成全表删除。</p>
     */
    int deleteByPageId(@Param("pageId") long pageId);
}
