package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.yunxi.definition.Tenant;
import io.yunxi.fabric.CrossInstanceEventBus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 配置写入与变更信号原子性契约：配置数据落库与变更日志写入必须在同一本地事务。
 *
 * <p>若日志表缺失（模拟"信号写入失败"），配置写入必须整体回滚——绝不出现"数据已变、信号永缺"
 * 这种导致其它实例永久陈旧的缺口。</p>
 */
class JdbcBackedConfigCenterAtomicSignalTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-atomic;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_atomic_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("DELETE FROM yunxi_atomic_config");
            // 故意不创建 config_change_log 表：信号写入必然失败。
            st.execute("DROP TABLE IF EXISTS yunxi_atomic_config_change_log");
        }
    }

    @Test
    void configWriteRollsBackWhenChangeLogWriteFails() throws Exception {
        JdbcBackedConfigCenter center = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_atomic_");

        assertThatThrownBy(() -> center.registerTenant(Tenant.active("t-atomic", "原子租户")))
                .as("信号写入失败应让整个写事务失败（fail-fast，不静默）")
                .isInstanceOf(RuntimeException.class);

        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT COUNT(*) FROM yunxi_atomic_config WHERE kind='tenant' AND item_id='t-atomic'")) {
            rs.next();
            assertThat(rs.getInt(1)).as("信号失败时配置数据必须回滚，不得留下无信号的孤行").isZero();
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
        public Connection getConnection() throws java.sql.SQLException {
            return DriverManager.getConnection(url, user, password);
        }

        @Override
        public Connection getConnection(String username, String password) throws java.sql.SQLException {
            return DriverManager.getConnection(url, username, password);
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
