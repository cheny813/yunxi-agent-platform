package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.definition.Tenant;
import io.yunxi.fabric.CrossInstanceEventBus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 变更日志回放契约：读路径从 DB 变更日志自证新鲜，
 * 不依赖 Redis 版本信号或瞬时广播——即使版本栅栏完全失效，其它实例也能追平。
 */
class JdbcBackedConfigCenterLogReplayTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-replay;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_replay_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_replay_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
            st.execute("DELETE FROM yunxi_replay_config");
            st.execute("DELETE FROM yunxi_replay_config_change_log");
        }
    }

    @Test
    void otherInstanceCatchesUpEvenWhenRedisVersionStaysFresh() {
        // Redis 在线且版本恒 0（模拟 bump 失败 / 崩溃缺口）：版本栅栏始终认为 fresh，
        // 唯一能发现新数据的途径是 DB 变更日志——验证快路径不会绕过日志追平。
        org.springframework.data.redis.core.StringRedisTemplate redis =
                mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        org.springframework.data.redis.core.ValueOperations<String, String> valueOps = mock(
                org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        ConfigRevisionGate stuckGate = new ConfigRevisionGate(redis, "yunxi_replay_stuck_");

        JdbcBackedConfigCenter writer = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_replay_", stuckGate);
        JdbcBackedConfigCenter reader = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_replay_", stuckGate);

        writer.registerTenant(Tenant.active("t-stuck", "版本停滞租户"));

        // 版本栅栏认为 fresh（0 <= 0），但 reader 仍须通过 DB 日志看到新数据。
        assertThat(reader.getTenant("t-stuck")).as("Redis bump 失败时读路径仍须查 DB 日志追平").isPresent();
    }

    @Test
    void otherInstanceCatchesUpViaDbLogWithoutRedisSignal() {
        // 两个实例都使用 noOp 版本栅栏（模拟 Redis 完全不可用）：信号只剩 DB 变更日志。
        JdbcBackedConfigCenter writer = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_replay_", ConfigRevisionGate.noOp());
        JdbcBackedConfigCenter reader = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_replay_", ConfigRevisionGate.noOp());

        writer.registerTenant(Tenant.active("t-1", "租户一"));

        // reader 构造期镜像为空；读路径必须从 DB 变更日志追平（不经过 Redis / 广播）。
        assertThat(reader.getTenant("t-1")).as("读路径应通过 DB 日志自证新鲜").isPresent();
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
