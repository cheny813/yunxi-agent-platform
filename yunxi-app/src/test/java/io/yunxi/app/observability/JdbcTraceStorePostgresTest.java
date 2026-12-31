package io.yunxi.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceSummary;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link JdbcTraceStore} 行为测试（真实 PostgreSQL 测试库，与 ConfigCenter 系列同环境）。
 *
 * <p>upsert 采用 PostgreSQL 原生 {@code ON CONFLICT} 语法，无法用 H2 兼容模式近似，
 * 故用真实 Postgres 验证完整语义：写入/读取往返、同 traceId 幂等覆盖、租户强制过滤查询、
 * 时间倒序分页、保留期分批清理。落库写入经有界异步队列，读到刚写入的数据是最终一致的——
 * 各用例在断言前调用 {@code close()} 排干写队列，保证确定性。</p>
 */
class JdbcTraceStorePostgresTest {

    private static final String JDBC_URL = "jdbc:postgresql://127.0.0.1:5432/yunxi_test_config";

    private JdbcTraceStore store;

    @BeforeEach
    void setUp() throws SQLException {
        DataSource dataSource = new DriverManagerDataSource(JDBC_URL, "postgres", "postgres");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS yunxi_trace_test");
            statement.execute("CREATE TABLE yunxi_trace_test ("
                    + "trace_id VARCHAR(128) NOT NULL, "
                    + "tenant_id VARCHAR(128) NOT NULL, "
                    + "user_id VARCHAR(255) NOT NULL, "
                    + "session_id VARCHAR(255) NOT NULL, "
                    + "created_at VARCHAR(40) NOT NULL, "
                    + "spans_json TEXT NOT NULL, "
                    + "span_count INT NOT NULL, "
                    + "status VARCHAR(16) NOT NULL DEFAULT 'OK', "
                    + "error_count INT NOT NULL DEFAULT 0, "
                    + "duration_ms BIGINT NOT NULL DEFAULT 0, "
                    + "root_error VARCHAR(500) NOT NULL DEFAULT '', "
                    + "entry_name VARCHAR(255) NOT NULL DEFAULT '', "
                    + "source VARCHAR(32) NOT NULL DEFAULT 'agent', "
                    + "PRIMARY KEY (trace_id))");
            statement.execute("CREATE INDEX idx_trace_test_tenant_created ON yunxi_trace_test (tenant_id, created_at)");
            statement.execute("CREATE INDEX idx_trace_test_tenant_session ON yunxi_trace_test (tenant_id, session_id)");
            statement.execute("CREATE INDEX idx_trace_test_tenant_user ON yunxi_trace_test (tenant_id, user_id)");
        }
        store = new JdbcTraceStore(dataSource, "yunxi_trace_test");
    }

    private static TraceRecord rec(String traceId, String tenantId, String userId, Instant createdAt) {
        return new TraceRecord(traceId, userId, tenantId, "sess-1", createdAt,
                List.of(Map.of("span", "invoke_agent"), Map.of("name", "llm")));
    }

    /** 排干异步写队列：断言或运维操作前调用，使「刚写入」对读路径确定可见。 */
    private void drain() {
        store.close();
    }

    /** 写入后排干写队列再按 traceId 读取：字段与 spans 往返一致。 */
    @Test
    void recordThenReadRoundTripsFieldsAndSpans() {
        Instant now = Instant.now();
        store.record(rec("t-1", "tenant-a", "u-1", now));
        drain();

        TraceRecord read = store.read("t-1");
        assertNotNull(read, "写入的轨迹应能读回");
        assertEquals("t-1", read.traceId());
        assertEquals("tenant-a", read.tenantId());
        assertEquals("u-1", read.userId());
        assertEquals("sess-1", read.sessionId());
        assertEquals(now, read.createdAt());
        assertEquals(2, read.spans().size());
        assertEquals("invoke_agent", read.spans().get(0).get("span"));
    }

    /** 不存在的 traceId 读到 null。 */
    @Test
    void readMissingReturnsNull() {
        assertNull(store.read("missing"));
    }

    /** 同 traceId 二次写入幂等覆盖：spans 更新为最新，不产生第二行。 */
    @Test
    void recordSameTraceIdOverwritesSpans() {
        Instant now = Instant.now();
        store.record(new TraceRecord("t-1", "u-1", "tenant-a", "sess-1", now,
                List.of(Map.of("span", "v1"))));
        store.record(new TraceRecord("t-1", "u-1", "tenant-a", "sess-1", now,
                List.of(Map.of("span", "v2"), Map.of("span", "v3"))));
        drain();

        TraceRecord read = store.read("t-1");
        assertEquals(2, read.spans().size(), "同 traceId 覆盖后应为最新 spans");
        assertEquals("v3", read.spans().get(1).get("span"));
    }

    /** 租户强制过滤：查询只命中归属租户，创建时间倒序；列表投影携带 span 计数、不含 spans 正文。 */
    @Test
    void queryFiltersByTenantAndOrdersByCreatedDesc() {
        Instant base = Instant.now();
        store.record(rec("t-1", "tenant-a", "u-1", base.minusSeconds(30)));
        store.record(rec("t-2", "tenant-b", "u-1", base.minusSeconds(20)));
        store.record(rec("t-3", "tenant-a", "u-1", base));
        drain();

        List<TraceSummary> result = store.query(
                new TraceQuery("tenant-a", null, null, null, null, 0, 50));

        assertEquals(2, result.size(), "查询必须只命中归属租户");
        assertEquals("t-3", result.get(0).traceId(), "创建时间倒序");
        assertEquals("t-1", result.get(1).traceId());
        assertEquals(2, result.get(0).spanCount(), "列表投影应携带 span 计数");
        assertEquals("tenant-a", result.get(0).tenantId());
    }

    /** 可选条件过滤 + 分页：userId/sessionId/时间范围/offset+limit。 */
    @Test
    void queryHonorsOptionalFiltersAndPagination() {
        Instant base = Instant.now();
        store.record(rec("t-1", "tenant-a", "u-1", base.minusSeconds(40)));
        store.record(rec("t-2", "tenant-a", "u-2", base.minusSeconds(30)));
        store.record(rec("t-3", "tenant-a", "u-1", base.minusSeconds(20)));
        store.record(rec("t-4", "tenant-a", "u-1", base));
        drain();

        List<TraceSummary> byUser = store.query(new TraceQuery(
                "tenant-a", "u-1", null, null, null, 0, 50));
        assertEquals(3, byUser.size(), "userId 过滤");
        assertEquals("t-4", byUser.get(0).traceId());

        List<TraceSummary> bySession = store.query(new TraceQuery(
                "tenant-a", null, "sess-1", null, null, 0, 50));
        assertEquals(4, bySession.size(), "sessionId 过滤");

        List<TraceSummary> byRange = store.query(new TraceQuery(
                "tenant-a", null, null, base.minusSeconds(35), base.minusSeconds(15), 0, 50));
        assertEquals(2, byRange.size(), "时间范围过滤");
        assertEquals("t-3", byRange.get(0).traceId());

        List<TraceSummary> paged = store.query(new TraceQuery(
                "tenant-a", null, null, null, null, 1, 2));
        assertEquals(2, paged.size(), "offset+limit 分页");
        assertEquals("t-3", paged.get(0).traceId());
        assertEquals("t-2", paged.get(1).traceId());
    }

    /** 保留期清理：只删早于截止时刻的行，其余行（含其它租户）不受影响。 */
    @Test
    void purgeOlderThanRemovesOnlyExpiredRows() {
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofDays(30));
        store.record(rec("t-old-a", "tenant-a", "u-1", cutoff.minusSeconds(3600)));
        store.record(rec("t-keep", "tenant-a", "u-1", now));
        store.record(rec("t-old-b", "tenant-b", "u-1", cutoff.minusSeconds(7200)));
        drain();

        int removed = store.purgeOlderThan(cutoff);

        assertEquals(2, removed, "清理是全表运维操作，过期行不分租户一律删除");
        assertNull(store.read("t-old-a"));
        assertNull(store.read("t-old-b"));
        assertNotNull(store.read("t-keep"), "保留期内的记录不受影响");
        assertEquals(1, store.query(
                new TraceQuery("tenant-a", null, null, null, null, 0, 50)).size());
    }

    /** 全部过期时清空；无过期行时零删除。 */
    @Test
    void purgeBoundaryReturnsZeroWhenNothingExpired() {
        Instant now = Instant.now();
        store.record(rec("t-1", "tenant-a", "u-1", now.minus(Duration.ofDays(1))));
        drain();

        assertEquals(0, store.purgeOlderThan(now.minus(Duration.ofDays(30))),
                "保留期内无过期行，清理返回 0");
    }

    /** 过期行数超过单批上限时分批续删，总数不漏（分批删除的循环终止语义）。 */
    @Test
    void purgeRemovesMoreThanOneBatchOfExpiredRows() throws SQLException {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));
        int expiredRows = 501;
        try (Connection connection = DriverManager.getConnection(JDBC_URL, "postgres", "postgres");
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO yunxi_trace_test (trace_id, tenant_id, user_id, session_id,"
                             + " created_at, spans_json, span_count) VALUES (?, 'tenant-a', 'u-1', 's',"
                             + " '" + io.yunxi.observability.IsoTimestamps.fixedWidth(cutoff.minusSeconds(3600))
                             + "', '[]', 0)")) {
            for (int i = 0; i < expiredRows; i++) {
                insert.setString(1, "t-bulk-" + i);
                insert.addBatch();
            }
            insert.executeBatch();
        }

        assertEquals(expiredRows, store.purgeOlderThan(cutoff),
                "过期行数超过单批上限时必须分批续删至全部清空");
    }

    /**
     * 整秒时间边界必须命中：created_at 落库为定宽 9 位纳秒格式，字典序与时间序严格一致。
     * 变长 ISO 格式下 {@code '...:00.500Z' < '...:00Z'}（'.'(0x2E) &lt; 'Z'(0x5A)），
     * 整秒 from 边界会漏掉该秒内全部带小数的记录。
     */
    @Test
    void integerSecondBoundaryIsInclusiveUnderFixedWidthFormat() {
        Instant base = Instant.parse("2026-02-05T00:00:00Z");
        store.record(rec("t-frac", "tenant-a", "u-1", base.plusMillis(500)));
        store.record(rec("t-whole", "tenant-a", "u-1", base));
        drain();

        List<TraceSummary> fromBoundary = store.query(new TraceQuery(
                "tenant-a", null, null, base, null, 0, 50));
        assertEquals(2, fromBoundary.size(),
                "整秒 from 边界必须含该秒内带小数的记录（定宽格式下字典序=时间序）");

        List<TraceSummary> ordered = store.query(
                new TraceQuery("tenant-a", null, null, null, null, 0, 50));
        assertEquals("t-frac", ordered.get(0).traceId(),
                "同秒内小数记录时间更晚，倒序应排前（变长格式会字典序颠倒）");
        assertEquals("t-whole", ordered.get(1).traceId());
    }

    /** 单行坏数据只跳过该行并 WARN，不得令整页查询返回空。 */
    @Test
    void querySkipsCorruptedRowInsteadOfEmptyingPage() throws SQLException {
        Instant now = Instant.now();
        store.record(rec("t-good", "tenant-a", "u-1", now));
        drain();
        try (Connection connection = DriverManager.getConnection(JDBC_URL, "postgres", "postgres");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO yunxi_trace_test (trace_id, tenant_id, user_id, session_id,"
                    + " created_at, spans_json, span_count) VALUES ('t-bad', 'tenant-a', 'u-1', 's',"
                    + " 'not-a-time', '[]', 0)");
        }

        List<TraceSummary> result = store.query(
                new TraceQuery("tenant-a", null, null, null, null, 0, 50));
        assertEquals(1, result.size(), "坏行跳过，好行照常返回");
        assertEquals("t-good", result.get(0).traceId());
    }

    /** 极简 DataSource：每次返回新连接，直连 Postgres 测试库。 */
    private static final class DriverManagerDataSource implements DataSource {
        private final String url;
        private final String user;
        private final String password;

        DriverManagerDataSource(String url, String user, String password) {
            this.url = url;
            this.user = user;
            this.password = password;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(url, user, password);
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return DriverManager.getConnection(url, username, password);
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("not supported"); }
        @Override
        public boolean isWrapperFor(Class<?> iface) { return false; }
        @Override
        public void setLogWriter(java.io.PrintWriter out) { }
        @Override
        public java.io.PrintWriter getLogWriter() { return null; }
        @Override
        public void setLoginTimeout(int seconds) { }
        @Override
        public int getLoginTimeout() { return 0; }
        @Override
        public java.util.logging.Logger getParentLogger() { return java.util.logging.Logger.getGlobal(); }
    }
}
