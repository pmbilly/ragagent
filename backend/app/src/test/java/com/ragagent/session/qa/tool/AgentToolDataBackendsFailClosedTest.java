package com.ragagent.session.qa.tool;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D3：未配置 ragagent_tool 且未显式 opt-in 时，受控 SQL 必须 fail-closed。 */
class AgentToolDataBackendsFailClosedTest {

    @Test
    @DisplayName("无 tool 模板 + allowMainFallback=false → 拒绝执行，不回退主库")
    void securedSqlFailsClosedWithoutToolAccount() {
        AgentToolKbBackends kbBackends = mock(AgentToolKbBackends.class);
        AgentToolDataBackends backends = new AgentToolDataBackends(
                mock(KnowledgeEntryReadPort.class),
                mock(ChunkFaqReadPort.class),
                mock(KnowledgeContentWritePort.class),
                kbBackends,
                mock(DataSource.class),
                false);

        assertThatThrownBy(() -> backends.sqlQueryExecutor().query("SELECT 1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不允许回退主 DataSource");
    }
}
