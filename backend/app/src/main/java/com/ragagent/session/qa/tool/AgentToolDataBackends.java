package com.ragagent.session.qa.tool;

import com.ragagent.agenttools.api.DocChunkAssembler;
import com.ragagent.agenttools.datasource.DataAnalysisTool;
import com.ragagent.agenttools.datasource.DataSchemaTool;
import com.ragagent.agenttools.sql.DatabaseQueryTool;
import com.ragagent.knowledge.api.SearchAuth;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.ChunkPageView;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code AgentToolBackends} 的**data_* 工具簇**：data_schema 的 knowledge/chunk 取数、
 * data_analysis 的知识装载与文件物化、受控 SQL 的只读执行。
 *
 * <p>受控 SQL 专用只读模板 {@code ragagentToolJdbc} 未配置且未显式 opt-in
 * {@code ragagent.tools.db.allow-main-fallback=true} 时**fail-closed**（生产不允许
 * 回退主库）；本地显式 opt-in 的回落仍受连接级 READ ONLY + statement timeout 保护。</p>
 */
@Component
final class AgentToolDataBackends {

    /** 受控 SQL 的只读执行：连接级 READ ONLY + statement timeout，防写与长查询。 */
    private static final int SQL_TIMEOUT_SECONDS = 10;

    private final KnowledgeEntryReadPort entryRead;
    private final ChunkFaqReadPort chunkFaqRead;
    private final KnowledgeContentWritePort contentWrite;
    private final AgentToolKbBackends kbBackends;
    private final JdbcTemplate jdbc;
    /** 本地开发显式 opt-in 才允许回落主库；生产默认 false = fail-closed。 */
    private final boolean allowMainFallback;

    /** 受控 SQL 专用只读模板；未配置 tool 账号时为 null。 */
    @Autowired(required = false)
    @Qualifier("ragagentToolJdbc")
    private JdbcTemplate toolJdbc;

    AgentToolDataBackends(KnowledgeEntryReadPort entryRead,
                          ChunkFaqReadPort chunkFaqRead,
                          KnowledgeContentWritePort contentWrite,
                          AgentToolKbBackends kbBackends,
                          DataSource dataSource,
                          @Value(
                                  "${ragagent.tools.db.allow-main-fallback:false}")
                          boolean allowMainFallback) {
        this.entryRead = entryRead;
        this.chunkFaqRead = chunkFaqRead;
        this.contentWrite = contentWrite;
        this.kbBackends = kbBackends;
        this.jdbc = new JdbcTemplate(dataSource);
        this.allowMainFallback = allowMainFallback;
    }

    /**
     * data_analysis 的知识装载：GetKnowledgeByIDOnly（无租户过滤，scope 由
     * WithSearchTargets 把守）。
     */
    public DataAnalysisTool.KnowledgeLoader dataAnalysisKnowledgeLoader() {
        return knowledgeId -> {
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
            if (k == null) {
                return null;
            }
            return new DataAnalysisTool.KnowledgeData(
                    k.getId(), k.getKnowledgeBaseId(),
                    k.getTenantId() == null ? 0L : k.getTenantId(),
                    k.getFileType(), k.getFilePath());
        };
    }

    /** data_analysis 的文件物化：知识文件 → 带正确扩展名的本地临时文件（用后即删）。 */
    public DataAnalysisTool.KnowledgeFileMaterializer knowledgeFileMaterializer() {
        return knowledge -> {
            if (knowledge == null || knowledge.filePath() == null
                    || knowledge.filePath().isEmpty()) {
                throw new IllegalArgumentException("knowledge file path is empty");
            }
            byte[] content = contentWrite.readKnowledgeFile(knowledge.tenantId(),
                    knowledge.filePath());
            String path = knowledge.filePath();
            int dot = path.lastIndexOf('.');
            String ext = dot >= 0 ? path.substring(dot) : "";
            try {
                Path tmp = Files.createTempFile("data-analysis-", ext);
                Files.write(tmp, content);
                return tmp;
            } catch (IOException e) {
                throw new RuntimeException(
                        "failed to materialize knowledge file: " + e.getMessage(), e);
            }
        };
    }

    /** data_schema 按 id 取 knowledge（拿 tenant 用）。 */
    public DataSchemaTool.KnowledgeLookup dataSchemaKnowledgeLookup() {
        return knowledgeId -> {
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
            if (k == null) {
                return null;
            }
            return new DataSchemaTool.KnowledgeView(k.getId(),
                    k.getTenantId() == null ? 0L : k.getTenantId());
        };
    }

    /** 分页取 chunk（先按租户取 knowledge 行）。 */
    public DataSchemaTool.ChunkLister dataSchemaChunkLister() {
        return (knowledgeId, page, pageSize, chunkTypes, enabled) -> {
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
            long tenant = k == null || k.getTenantId() == null ? 0L : k.getTenantId();
            int offset = Math.max(page - 1, 0) * Math.max(pageSize, 0);
            ChunkPageView p = chunkFaqRead.listPagedChunksByKnowledgeId(
                    tenant, knowledgeId, offset, pageSize, chunkTypes, null,
                    "", "", "", "", enabled);
            List<DataSchemaTool.ChunkView> out = new ArrayList<>();
            for (ChunkRowView c : p.items()) {
                out.add(new DataSchemaTool.ChunkView(AgentToolBackends.nz(c.getChunkType()),
                        c.getContent()));
            }
            return out;
        };
    }

    /** scopeEnforced 时的授权器。 */
    public DataSchemaTool.ScopeAuthorizer dataSchemaScopeAuthorizer(
            SearchTarget.SearchTargets targets) {
        return knowledgeId -> {
            SearchAuth.KnowledgeView scoped = SearchAuth.authorizeKnowledgeInSearchTargets(
                    targets, knowledgeId,
                    DocChunkAssembler.asScopeReader(kbBackends.knowledgeInfoReader()));
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(scoped.id());
            return new DataSchemaTool.KnowledgeView(scoped.id(),
                    k == null || k.getTenantId() == null ? 0L : k.getTenantId());
        };
    }

    /** 执行受控 SQL 并遍历结果行（值类型约定见 seam 文档）。 */
    public DatabaseQueryTool.SqlQueryExecutor sqlQueryExecutor() {
        return this::executeSecuredSql;
    }

    private DatabaseQueryTool.QueryResult executeSecuredSql(String securedSql) {
        JdbcTemplate queryJdbc;
        if (toolJdbc != null) {
            queryJdbc = toolJdbc;
        } else if (allowMainFallback) {
            queryJdbc = jdbc;
        } else {
            throw new IllegalStateException(
                    "受控 SQL 专用只读账号未配置（ragagent.tools.db.*）；生产不允许回退主 DataSource。"
                            + "本地开发需显式设置 ragagent.tools.db.allow-main-fallback=true");
        }
        return queryJdbc.execute((ConnectionCallback<DatabaseQueryTool.QueryResult>) connection -> {
            boolean wasReadOnly = connection.isReadOnly();
            try {
                // 只读事务：即使 SqlGuard 漏掉写语义，数据库也会拒绝（PG 会下发会话级只读特征）。
                if (!wasReadOnly) {
                    connection.setReadOnly(true);
                }
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(SQL_TIMEOUT_SECONDS);
                    try (ResultSet rs = statement.executeQuery(securedSql)) {
                        ResultSetMetaData md = rs.getMetaData();
                        int n = md.getColumnCount();
                        List<String> columns = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            columns.add(md.getColumnLabel(i));
                        }
                        List<List<Object>> rows = new ArrayList<>();
                        while (rs.next()) {
                            List<Object> row = new ArrayList<>(n);
                            for (int i = 1; i <= n; i++) {
                                row.add(coerceSqlValue(rs.getObject(i)));
                            }
                            rows.add(row);
                        }
                        return new DatabaseQueryTool.QueryResult(columns, rows);
                    }
                }
            } finally {
                // 归还前恢复，避免只读标记污染连接池里的下一位借用者。
                if (!wasReadOnly) {
                    connection.setReadOnly(false);
                }
            }
        });
    }

    /**
     * SQL 结果值的类型收敛：文本→String、整型→Long、浮点→Double、数值→BigDecimal、布尔→Boolean；
     * uuid/时间类型统一 toString（与既有线格式一致）。
     */
    private static Object coerceSqlValue(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Integer || v instanceof Short || v instanceof Byte) {
            return ((Number) v).longValue();
        }
        if (v instanceof byte[] b) {
            return new String(b, StandardCharsets.UTF_8);
        }
        if (v instanceof UUID || v instanceof Timestamp
                || v instanceof Date || v instanceof Time) {
            return v.toString();
        }
        return v;
    }
}
