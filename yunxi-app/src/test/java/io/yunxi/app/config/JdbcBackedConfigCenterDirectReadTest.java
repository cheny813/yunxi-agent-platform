package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.fabric.CrossInstanceEventBus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 安全闸门直读契约：Direct 方法绕开本地镜像直读 MySQL 真相源，
 * 在 follower / 版本栅栏落后期间仍能观察到其它实例已提交的撤销/停用。
 */
class JdbcBackedConfigCenterDirectReadTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-direct;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;
    private JdbcBackedConfigCenter center;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_direct_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_direct_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
            st.execute("DELETE FROM yunxi_direct_config");
            st.execute("DELETE FROM yunxi_direct_config_change_log");
        }
        center = new JdbcBackedConfigCenter(dataSource, mock(CrossInstanceEventBus.class), "yunxi_direct_");
    }

    @Test
    void credentialDirectReadSeesDbRevocationWhileImageIsStale() throws Exception {
        ApplicationCredential credential = ApplicationCredential.active("app-1", "key-1", "secret", "hash");
        center.registerCredential(credential);

        // 模拟另一实例已提交撤销：直接改 DB，不触发本实例镜像重载。
        execute("UPDATE yunxi_direct_config SET payload = REPLACE(payload, 'ACTIVE', 'REVOKED') "
                + "WHERE kind = 'application_credential' AND item_id = 'app-1:key-1'");
        freezeLogCursor();

        assertThat(center.getCredential("app-1", "key-1").orElseThrow().status())
                .as("镜像未刷新时仍见旧状态（离线语义）")
                .isEqualTo(ApplicationCredentialStatus.ACTIVE);
        assertThat(center.getCredentialDirect("app-1", "key-1").orElseThrow().status())
                .as("直读必须看到 DB 中其它实例已提交的撤销")
                .isEqualTo(ApplicationCredentialStatus.REVOKED);
    }

    @Test
    void tenantDirectReadSeesDbSuspensionWhileImageIsStale() throws Exception {
        center.registerTenant(Tenant.active("t-1", "机构一"));

        execute("UPDATE yunxi_direct_config SET payload = REPLACE(payload, 'ACTIVE', 'SUSPENDED') "
                + "WHERE kind = 'tenant' AND item_id = 't-1'");
        freezeLogCursor();

        assertThat(center.getTenant("t-1").orElseThrow().status()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(center.getTenantDirect("t-1").orElseThrow().status()).isEqualTo(TenantStatus.SUSPENDED);
    }

    @Test
    void applicationDirectReadSeesDbSuspensionWhileImageIsStale() throws Exception {
        center.registerApplication(RegisteredApplication.active("app-1", "t-1"));

        // ApplicationStatus 序列化值非字面 "ACTIVE"，用 Jackson 构造完整 SUSPENDED JSON 写回真相源。
        String suspendedJson = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
                RegisteredApplication.active("app-1", "t-1").withStatus(
                        io.yunxi.definition.ApplicationStatus.SUSPENDED));
        execute("UPDATE yunxi_direct_config SET payload = '" + suspendedJson.replace("'", "''") + "' "
                + "WHERE kind = 'registered_application' AND item_id = 'app-1'");
        freezeLogCursor();

        assertThat(center.getApplication("app-1").orElseThrow().status().name()).isEqualTo("ACTIVE");
        assertThat(center.getApplicationDirect("app-1").orElseThrow().status().name()).isEqualTo("SUSPENDED");
    }

    /** 冻结日志游标到当前末尾，使镜像读不会因日志追平而刷新——模拟 follower 落后窗口。 */
    private void freezeLogCursor() {
        try {
            java.lang.reflect.Field f = JdbcBackedConfigCenter.class.getDeclaredField("lastSeenSeq");
            f.setAccessible(true);
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
                 java.sql.ResultSet rs = st.executeQuery(
                         "SELECT COALESCE(MAX(seq), 0) FROM yunxi_direct_config_change_log")) {
                rs.next();
                f.setLong(center, rs.getLong(1));
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void execute(String sql) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    /** 测试用极简 DataSource。 */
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
