package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CallerPolicyRule;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * JdbcBackedConfigCenter 调用者策略契约：落库 + 内存镜像读取 + 最新胜出覆盖 +
 * 启动期加载 + 移除，跨实例失效广播复用 TENANT_CONFIG_CHANGED。
 */
class JdbcBackedConfigCenterCallerPolicyTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-caller-policy-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;
    private CrossInstanceEventBus eventBus;
    private JdbcBackedConfigCenter center;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new H2DataSource(JDBC_URL, "sa", "");
        try (java.sql.Connection c = dataSource.getConnection();
             java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
        }
        eventBus = mock(CrossInstanceEventBus.class);
        center = new JdbcBackedConfigCenter(dataSource, eventBus, "yunxi_test_");
    }

    @Test
    void registerCallerPolicy_persistsToDb_andReadsFromMemoryImage() {
        center.registerCallerPolicy(policy());

        assertEquals(Optional.of("db_query"),
                center.getCallerPolicy("t1", "user:u1").map(p -> p.deny().get(0).toolName()));
        assertTrue(rowCount("yunxi_test_config", "caller_policy", "t1:user:u1") == 1,
                "调用者策略必须落库（真相源），不能只在内存");
        verify(eventBus).publish(any());
    }

    @Test
    void registerCallerPolicy_onDuplicate_latestWinsSingleRow() {
        center.registerCallerPolicy(policy());
        center.registerCallerPolicy(new CallerPolicy("t1", "user:u1",
                List.of(new CallerPolicyRule("web_search", null, null)),
                List.of(), List.of(), "2026-12-03T01:00:00Z"));

        assertEquals(1, center.getCallerPolicy("t1", "user:u1").orElseThrow().allow().size(),
                "同键覆盖最新胜出");
        assertEquals(0, center.getCallerPolicy("t1", "user:u1").orElseThrow().deny().size());
        assertTrue(rowCount("yunxi_test_config", "caller_policy", "t1:user:u1") == 1,
                "同键重复写入必须覆盖同一行");
    }

    @Test
    void startupLoadsCallerPoliciesFromDb() {
        center.registerCallerPolicy(policy());

        JdbcBackedConfigCenter reloaded = new JdbcBackedConfigCenter(dataSource, eventBus, "yunxi_test_");

        assertEquals(1, reloaded.listCallerPolicies().size());
        assertEquals(Optional.of("db_query"),
                reloaded.getCallerPolicy("t1", "user:u1").map(p -> p.deny().get(0).toolName()));
    }

    @Test
    void removeCallerPolicy_deletesFromDbAndImage_andBroadcasts() {
        center.registerCallerPolicy(policy());

        center.removeCallerPolicy("t1", "user:u1");

        assertEquals(0, center.listCallerPolicies().size());
        assertTrue(rowCount("yunxi_test_config", "caller_policy", "t1:user:u1") == 0);
        verify(eventBus, atLeastOnce()).publish(org.mockito.ArgumentMatchers.argThat(
                e -> e.getType() == CrossInstanceEventType.TENANT_CONFIG_CHANGED));
    }

    private CallerPolicy policy() {
        return new CallerPolicy("t1", "user:u1",
                List.of(),
                List.of(new CallerPolicyRule("db_query", "table=users", null)),
                List.of(new CallerPolicyRule("deploy_tool", null, null)),
                "2026-12-03T00:00:00Z");
    }

    private int rowCount(String table, String kind, String id) {
        try (java.sql.Connection c = dataSource.getConnection();
             java.sql.Statement s = c.createStatement();
             java.sql.ResultSet rs = s.executeQuery(
                     "SELECT COUNT(*) FROM " + table + " WHERE kind='" + kind + "' AND item_id='" + id + "'")) {
            rs.next();
            return rs.getInt(1);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 极简 DataSource：每次返回新连接，供 H2 内存库测试（与身份绑定测试同基建）。 */
    private static final class H2DataSource implements DataSource {
        private final String url;
        private final String user;
        private final String password;

        H2DataSource(String url, String user, String password) {
            this.url = url;
            this.user = user;
            this.password = password;
        }

        @Override
        public java.sql.Connection getConnection() throws java.sql.SQLException {
            return java.sql.DriverManager.getConnection(url, user, password);
        }

        @Override
        public java.sql.Connection getConnection(String username, String password) throws java.sql.SQLException {
            return java.sql.DriverManager.getConnection(url, username, password);
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws java.sql.SQLException { throw new java.sql.SQLException("not supported"); }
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
