package com.ragagent.knowledge.mapper;

import com.ragagent.knowledge.mapper.row.GrepChunkRow;
import com.ragagent.knowledge.mapper.row.GrepKbScope;
import com.ragagent.knowledge.mapper.row.GrepTagScope;
import com.ragagent.knowledge.mapper.row.KnowledgeCountRow;
import com.ragagent.knowledge.mapper.row.KnowledgeTagPairRow;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * grep 工具的知识检索（Task 8：从 AgentToolKbBackends 收回 knowledge 属主域）。
 *
 * <p>正则方言三档：PG {@code ~*}、通用 {@code REGEXP}、H2 {@code REGEXP_LIKE(...,'i')}。
 * 范围三类 OR 组合（knowledge id / kb+tenant / kb+tenant+tag）；500 条上限与原 SQL 一致。</p>
 */
@Mapper
public interface GrepChunkMapper {

    List<GrepChunkRow> grepPostgres(@Param("knowledgeIds") List<Long> knowledgeIds,
                                    @Param("tagScopes") List<GrepTagScope> tagScopes,
                                    @Param("kbScopes") List<GrepKbScope> kbScopes,
                                    @Param("patterns") List<String> patterns);

    List<GrepChunkRow> grepGeneric(@Param("knowledgeIds") List<Long> knowledgeIds,
                                   @Param("tagScopes") List<GrepTagScope> tagScopes,
                                   @Param("kbScopes") List<GrepKbScope> kbScopes,
                                   @Param("patterns") List<String> patterns);

    List<GrepChunkRow> grepH2(@Param("knowledgeIds") List<Long> knowledgeIds,
                              @Param("tagScopes") List<GrepTagScope> tagScopes,
                              @Param("kbScopes") List<GrepKbScope> kbScopes,
                              @Param("patterns") List<String> patterns);

    List<KnowledgeCountRow> countEnabledChunks(@Param("knowledgeIds") List<Long> knowledgeIds);

    List<KnowledgeTagPairRow> tagIdsByKnowledgeIds(@Param("knowledgeIds") List<Long> knowledgeIds);
}
