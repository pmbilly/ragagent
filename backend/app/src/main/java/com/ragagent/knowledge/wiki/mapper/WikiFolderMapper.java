package com.ragagent.knowledge.wiki.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolder;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * wiki_folders 仓储语句。
 *
 * <p>落库隐式行为清单：</p>
 * <ul>
 *   <li><b>软删除</b>：每条查询显式 {@code deleted_at IS NULL}。</li>
 *   <li><b>排序</b>：{@code listChildFolders → sort_order ASC, name ASC}、
 *       {@code listAllFolders → depth ASC, path ASC}，显式写出。</li>
 *   <li><b>原子删除</b>："空判"和软删放在同一条 UPDATE 里，
 *       避免 service 先检查、并发 move/create 插入后留下悬空 folder_id。</li>
 * </ul>
 */
@Mapper
public interface WikiFolderMapper extends BaseMapper<WikiFolder> {

    WikiFolder selectFolderById(@Param("kbId") long kbId, @Param("id") long id);

    /** 按 (kb, parent, name) 取子目录。 */
    WikiFolder selectChildByName(@Param("kbId") long kbId,
                                 @Param("parentId") long parentId,
                                 @Param("name") String name);

    /** 直接子目录：sort_order ASC, name ASC */
    List<WikiFolder> listChildFolders(@Param("kbId") long kbId, @Param("parentId") long parentId);

    /** 全部目录：depth ASC, path ASC */
    List<WikiFolder> listAllFolders(@Param("kbId") long kbId);

    /**
     * 显式列更新（绕开零值省略，
     * 于是重命名成空串 / 移动成根 {@code ""} 都能落库）。
     */
    int updateFolder(WikiFolder folder);

    /**
     * 把"空判"和软删放进同一条 UPDATE。
     *
     * <p>service 层的先前检查可能被并发的页面移动 / 子目录创建抢跑；
     * "先查后删"会留下悬空的 folder_id，所以两个 NOT EXISTS 必须在同一语句里。</p>
     *
     * <p>返回 0 行时调用方再查一次是否存在，以区分"不存在"与"非空"。</p>
     */
    int softDeleteIfEmpty(@Param("kbId") long kbId, @Param("id") long id,
                          @Param("deletedAt") OffsetDateTime deletedAt);

    /** 软删 0 行后的兜底计数：判定"不存在"而非"非空" */
    long countLiveById(@Param("kbId") long kbId, @Param("id") long id);

    /**
     * 取物化路径，按 path 排序，
     * 截断到 maxPaths。folder 树是唯一真相来源，因此这里<b>不再扫页面行</b>。
     */
    List<String> listDistinctPaths(@Param("kbId") long kbId, @Param("maxPaths") int maxPaths);
}
