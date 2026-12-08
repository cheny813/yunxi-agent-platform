package io.yunxi.app.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.yunxi.observability.ScheduledRunQuery;
import io.yunxi.observability.ScheduledRunRecord;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link JdbcScheduledRunStore} 保留期清理行为测试（H2 内存库，MySQL 兼容模式）。
 *
 * <p>验证 purgeBefore 语句的真实删除语义：只删过期行，保留期内与其它租户的行不受影响。</p>
 */
class JdbcScheduledRunStoreH2Test {

    private JdbcScheduledRunStore store;

    @BeforeEach
    void setUp() throws SQLException {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:scheduled-runs;MODE=MySQL;DB_CLOSE_DELAY=-1");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS yunxi_scheduled_run");
            statement.execute("CREATE TABLE yunxi_scheduled_run ("
                    + "id BIGINT NOT NULL AUTO_INCREMENT, "
                    + "agent_id VARCHAR(255) NOT NULL, "
                    + "user_id VARCHAR(255) NOT NULL, "
                    + "session_id VARCHAR(255) NOT NULL, "
                    + "tenant_id VARCHAR(128) NOT NULL, "
                    + "status VARCHAR(32) NOT NULL, "
                    + "error_code VARCHAR(64) NOT NULL, "
                    + "description TEXT NOT NULL, "
                    + "text CLOB, "
                    + "started_at VARCHAR(40) NOT NULL, "
                    + "finished_at VARCHAR(40) NOT NULL, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                    + "PRIMARY KEY (id))");
        }
        store = new JdbcScheduledRunStore(dataSource, "yunxi_scheduled_run");
    }

    private static ScheduledRunRecord rec(String agentId, String tenantId, Instant finishedAt) {
        return new ScheduledRunRecord(agentId, "user-1", "session-1", tenantId,
                "OK", "", "描述", "回复文本", finishedAt.minusSeconds(5), finishedAt);
    }

    /** 清理只删除过期行：保留期内的行不受影响；过期行不分租户一律删除（运维清理是全表操作）。 */
    @Test
    void purgeOlderThanRemovesOnlyExpiredRows() {
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofDays(30));
        store.record(rec("agent-1", "tenant-a", cutoff.minusSeconds(3600)));
        store.record(rec("agent-1", "tenant-a", now));
        store.record(rec("agent-1", "tenant-b", cutoff.minusSeconds(7200)));

        int removed = store.purgeOlderThan(cutoff);

        assertEquals(2, removed, "两条过期记录都应被清理（清理是全表运维操作，不分租户）");
        List<ScheduledRunRecord> remaining = store.query(ScheduledRunQuery.of("tenant-a", 0, 50));
        assertEquals(1, remaining.size(), "保留期内的记录不受影响");
        assertEquals("tenant-a", remaining.get(0).tenantId());
    }

    /** 全部过期时清空；全部保留时零删除。 */
    @Test
    void purgeBoundaryReturnsZeroWhenNothingExpired() {
        Instant now = Instant.now();
        store.record(rec("agent-1", "tenant-a", now.minus(Duration.ofDays(1))));

        assertEquals(0, store.purgeOlderThan(now.minus(Duration.ofDays(30))),
                "保留期内无过期行，清理返回 0");
    }
}
