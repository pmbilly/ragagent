package com.ragagent.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.memory.domain.item.MemoryItemEmbedding;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code memory_item_embeddings} 的仓储。
 *
 * <h2>⚠️ 主键是 {@code item_id}，不是 {@code id}</h2>
 * <p>upsert 的冲突靶子是 {@code item_id}（PG 上就是主键）。</p>
 *
 * <h2>⚠️ {@code embedding} 列刻意不映射进实体</h2>
 * <p>它是 pgvector 的 {@code halfvec}，只在装了 extension 的 PG 上存在
 * （迁移 000095 条件创建）。只用裸 SQL 碰它——
 * 写进实体会让 H2 上的 insert 直接炸。所以下面两条向量 SQL 都写在 XML 里，
 * 且只在 {@code vectorColumnReady()} 为真时调用。</p>
 *
 * <h2>⚠️ 两条裸 SQL 的结果映射要显式声明</h2>
 * <p>自定义查询不会自动套实体上的 {@code @TableField(typeHandler=…)}，
 * 而 {@code vector} 是 {@code bytea} → 映射到 {@code byte[]} 没问题（JDBC 原生支持）。
 * 但为了让返回对象走同一套规则，这里仍由 XML 的 resultMap 显式声明——
 * 列名与属性名的下划线映射不依赖隐式自动映射。</p>
 */
@Mapper
public interface MemoryItemEmbeddingMapper extends BaseMapper<MemoryItemEmbedding> {

    /** 向量 upsert：冲突时更新 model_id, dims, vector, updated_at 四列。 */
    int upsertPostgres(@Param("e") MemoryItemEmbedding embedding);

    /**
     * H2 没有 {@code ON CONFLICT}：先删后插。
     *
     * <p>语义与 PG 的 {@code DO UPDATE} 有细微差别——这里的 created_at 会被重置
     * （PG 的 {@code DO UPDATE} 列集里**没有** created_at，所以 PG 上它保持原值）。
     * 为对齐这一点，仓储层在走这条路时会把已有的 created_at 读出来带上。</p>
     */
    int insertRow(@Param("e") MemoryItemEmbedding embedding);

    /**
     * 取单行（H2 的"先删后插"需要先读出已存在的 {@code created_at}，
     * 好让 upsert 的净效果与 PG 的 {@code DO UPDATE} 一致——PG 的列集里没有 created_at）。
     */
    MemoryItemEmbedding selectByItemId(@Param("itemId") Long itemId);

    /** 删一条记忆的向量（内容更新与删除路径共用）。 */
    int deleteByItemId(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId,
                       @Param("itemId") Long itemId);

    /** 物理删除该主体的全部向量（客户注销时的记忆擦除）。 */
    int deleteAllInScope(@Param("tenantId") long tenantId, @Param("subjectId") String subjectId);

    /** 按条目集合取向量：{@code item_id IN ? AND model_id = ?}。 */
    List<MemoryItemEmbedding> selectByItemIds(@Param("tenantId") long tenantId,
                                              @Param("subjectId") String subjectId,
                                              @Param("ids") List<Long> itemIds,
                                              @Param("modelId") Long modelId);

    /**
     * {@link com.ragagent.memory.repository.MemoryItemStore} 内存排名（rankInProcess）用的
     * "一次取全" SQL。
     *
     * <p>只取 {@code item_id} 与 {@code vector} 两列；{@code LIMIT} 是
     * {@code fallbackVectorScanCap}（5000）。</p>
     */
    List<MemoryItemEmbedding> selectScopedVectors(@Param("tenantId") long tenantId,
                                                  @Param("subjectId") String subjectId,
                                                  @Param("modelId") Long modelId,
                                                  @Param("dims") int dims,
                                                  @Param("kinds") List<String> kinds,
                                                  @Param("status") String status,
                                                  @Param("now") OffsetDateTime now,
                                                  @Param("limit") int limit);

    /**
     * 向量列回填的选行：只拿 blob、还没写进 vector 列的行。
     *
     * <p>只在 {@code vectorColumnReady()} 为真时调用（{@code embedding} 列可能不存在）。</p>
     */
    List<MemoryItemEmbedding> selectPendingVectorColumn(@Param("tenantId") long tenantId,
                                                        @Param("subjectId") String subjectId,
                                                        @Param("limit") int limit);

    /**
     * 数据库侧排名（rankInDatabase）：让数据库自己按余弦距离排序、只回前 k 条。
     *
     * <p><b>只在 {@code vectorColumnReady()} 为真时调用</b>（{@code embedding} 列与
     * {@code <=>} 运算符都是 pgvector 才有的东西）。SQL：</p>
     * <ul>
     *   <li>JOIN 条件同时带 {@code tenant_id}/{@code subject_id}——只按 id 连会跨主体；</li>
     *   <li>{@code e.dims = ?} 用**查询向量的长度**，与其它模型的向量不混算；</li>
     *   <li>{@code ORDER BY} 用的是**运算符本身**而不是算出来的 score，
     *       好让表达式与将来可能建的索引完全一致。</li>
     * </ul>
     *
     * <p>⚠️ 这条路径**没有测试覆盖**：H2 上没有 pgvector，测试恒走
     * {@code rankInProcess} 兜底。</p>
     */
    List<VectorHitRow> rankInDatabase(@Param("tenantId") long tenantId,
                                      @Param("subjectId") String subjectId,
                                      @Param("modelId") Long modelId,
                                      @Param("dims") int dims,
                                      @Param("kinds") List<String> kinds,
                                      @Param("status") String status,
                                      @Param("now") OffsetDateTime now,
                                      @Param("literal") String literal,
                                      @Param("limit") int limit);

    /**
     * 把 blob 同步进 pgvector 的 {@code halfvec} 列。
     *
     * <p>{@code ?::halfvec} 的强转是 PG 专有的，H2 上不可调用。</p>
     */
    int writeVectorColumn(@Param("itemId") Long itemId, @Param("literal") String literal);
}
