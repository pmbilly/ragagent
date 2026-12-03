package com.ragagent.vectorstore.mapper;

import com.ragagent.vectorstore.domain.VectorStore;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * vector_stores 表 Mapper。
 * List 排序 created_at DESC（与 wsp 的 ASC 相反，既有行为如此）。
 *
 * <p>SQL 在 {@code resources/mapper/vectorstore/VectorStoreMapper.xml}：结果侧用 resultMap
 * 挂两个 jsonb TypeHandler，写入侧 {@code #{...}} 显式挂 TypeHandler（Task 3）。</p>
 */
@Mapper
public interface VectorStoreMapper {

    VectorStore getById(@Param("tenantId") long tenantId, @Param("id") Long id);

    List<VectorStore> list(@Param("tenantId") long tenantId);

    int create(@Param("s") VectorStore store, @Param("now") OffsetDateTime now);

    /** 只改 name；engine/config/index 不可变。 */
    int updateName(@Param("s") VectorStore store, @Param("now") OffsetDateTime now);

    /** 只更新 connection_config（updated_at 由 NOW() 一并刷新）。 */
    int updateConnectionConfig(@Param("s") VectorStore store);

    int delete(@Param("tenantId") long tenantId, @Param("id") Long id);
}
