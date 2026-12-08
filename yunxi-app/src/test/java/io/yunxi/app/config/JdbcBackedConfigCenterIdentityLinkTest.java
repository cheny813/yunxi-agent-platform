package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * JdbcBackedConfigCenter 身份绑定契约：落库 + 内存镜像读取 + 最新胜出覆盖 +
 * 启动期加载 + 移除，跨实例失效广播复用 TENANT_CONFIG_CHANGED。
 */
class JdbcBackedConfigCenterIdentityLinkTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-identity-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;
    private CrossInstanceEventBus eventBus;
    private JdbcBackedConfigCenter center;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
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
    void registerIdentityLink_persistsToDb_andReadsFromMemoryImage() {
        center.registerIdentityLink(link());

        assertEquals(Optional.of("user-001"), center.getIdentityLink("t1", "dingtalk", "wx-1")
                .map(IdentityLink::canonicalUserId));
        assertTrue(rowCount("yunxi_test_config", "identity_link", "t1:dingtalk:wx-1") == 1,
                "身份绑定必须落库（真相源），不能只在内存");
        verify(eventBus).publish(any());
    }

    @Test
    void registerIdentityLink_onDuplicate_latestWinsSingleRow() {
        center.registerIdentityLink(link());
        center.registerIdentityLink(new IdentityLink("t1", "dingtalk", "wx-1", "user-002",
                IdentityLinkStatus.ACTIVE, "2026-12-03T01:00:00Z", 2));

        assertEquals("user-002", center.getIdentityLink("t1", "dingtalk", "wx-1")
                .orElseThrow().canonicalUserId());
        assertTrue(rowCount("yunxi_test_config", "identity_link", "t1:dingtalk:wx-1") == 1,
                "同键重复写入必须覆盖同一行，不能产生两行");
    }

    @Test
    void startupLoadsIdentityLinksFromDb() {
        center.registerIdentityLink(link());

        JdbcBackedConfigCenter reloaded = new JdbcBackedConfigCenter(dataSource, eventBus, "yunxi_test_");

        assertEquals(1, reloaded.listIdentityLinks().size());
        assertEquals(Optional.of("user-001"), reloaded.getIdentityLink("t1", "dingtalk", "wx-1")
                .map(IdentityLink::canonicalUserId));
    }

    @Test
    void removeIdentityLink_deletesFromDbAndImage_andBroadcasts() {
        center.registerIdentityLink(link());

        center.removeIdentityLink("t1", "dingtalk", "wx-1");

        assertEquals(0, center.listIdentityLinks().size());
        assertTrue(rowCount("yunxi_test_config", "identity_link", "t1:dingtalk:wx-1") == 0);
        verify(eventBus, org.mockito.Mockito.atLeastOnce())
                .publish(org.mockito.ArgumentMatchers.argThat(
                        e -> e.getType() == CrossInstanceEventType.TENANT_CONFIG_CHANGED));
    }

    private IdentityLink link() {
        return new IdentityLink("t1", "dingtalk", "wx-1", "user-001",
                IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1);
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

    /** 极简 DataSource：每次返回新连接，供 H2 内存库测试。 */
    private static final class SimpleDriverDataSource implements DataSource {
        private final String url;
        private final String user;
        private final String password;

        SimpleDriverDataSource(String url, String user, String password) {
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
