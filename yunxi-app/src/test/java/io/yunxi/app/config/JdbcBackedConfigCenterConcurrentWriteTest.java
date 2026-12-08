package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.fabric.CrossInstanceEventBus;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 配置中心并发写契约：租户族写路径整体替换快照时，跨类别并发写不得互相覆盖（lost-update）。
 *
 * <p>用 noOp 版本栅栏关闭"重载兜底"，让断言只检验本地快照的写并发正确性——
 * 若两个线程各读同一旧快照、后写覆盖先写对另一组件的更新，最终列表条数会明显少于写入数。</p>
 */
class JdbcBackedConfigCenterConcurrentWriteTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-concurrent;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
        try (java.sql.Connection c = dataSource.getConnection();
             java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_concurrent_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_concurrent_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
            st.execute("DELETE FROM yunxi_concurrent_config");
        }
    }

    @Test
    void concurrentCrossCategoryWritesDoNotLoseUpdates() throws Exception {
        JdbcBackedConfigCenter center = new JdbcBackedConfigCenter(
                dataSource, mock(CrossInstanceEventBus.class), "yunxi_concurrent_",
                ConfigRevisionGate.noOp());
        int count = 100;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            pool.submit(() -> {
                await(start);
                for (int i = 0; i < count; i++) {
                    center.registerTenant(Tenant.active("t-" + i, "租户" + i));
                }
            });
            pool.submit(() -> {
                await(start);
                for (int i = 0; i < count; i++) {
                    center.registerApplication(RegisteredApplication.active("app-" + i, "t-" + i));
                }
            });
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(center.listTenants()).as("并发写租户不得丢更新").hasSize(count);
        assertThat(center.listApplications()).as("并发写应用不得丢更新").hasSize(count);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 测试用极简 DataSource，直连 H2 内存库。 */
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
