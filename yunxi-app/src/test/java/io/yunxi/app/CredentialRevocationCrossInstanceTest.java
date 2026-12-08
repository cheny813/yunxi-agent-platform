package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.yunxi.app.config.JdbcBackedConfigCenter;
import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * 跨实例凭证撤销契约（广播完全失效）：两个实例共享 MySQL 与 Redis 版本键；
 * 实例 A 撤销后，实例 B 下次经 ConfigCenter 读凭证即追平快照，验签立即拒绝。
 */
class CredentialRevocationCrossInstanceTest {

    private static final String PREFIX = "yunxi:config:revision:";

    private final Map<String, String> redisVersions = new HashMap<>();
    private DataSource ds;
    private ConfigRevisionGate gate;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(valueOps.get(anyString())).thenAnswer(inv -> redisVersions.get(inv.getArgument(0)));
        when(valueOps.increment(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long next = Long.parseLong(redisVersions.getOrDefault(key, "0")) + 1;
            redisVersions.put(key, String.valueOf(next));
            return next;
        });
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        gate = new ConfigRevisionGate(redis, PREFIX);

        String url = "jdbc:h2:mem:credential-revocation;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
        ds = new SimpleDriverDataSource(url, "sa", "");
        try (Connection c = ds.getConnection(); java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE yunxi_test_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE yunxi_test_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void revokeOnA_withoutBroadcast_BAuthenticatesImmediatelyFalse() {
        JdbcBackedConfigCenter instanceA = new JdbcBackedConfigCenter(ds, null, "yunxi_test_", gate);
        JdbcBackedConfigCenter instanceB = new JdbcBackedConfigCenter(ds, null, "yunxi_test_", gate);
        ApplicationCredentialAuthenticator authB = new ApplicationCredentialAuthenticator(instanceB);

        ApplicationCredential active = ApplicationCredential.active(
                "app-1", "key-1", "pref", sha256("secret"));
        instanceA.registerCredential(active);
        assertThat(authB.authenticate("app-1", "key-1", "secret")).isTrue();

        // A 撤销；不触发任何广播（两实例 eventBus 均为 null）
        instanceA.registerCredential(active.withStatus(ApplicationCredentialStatus.REVOKED, null));

        assertThat(authB.authenticate("app-1", "key-1", "secret")).isFalse();
    }

    private static String sha256(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class SimpleDriverDataSource implements DataSource {
        private final String url;
        private final String user;
        private final String password;

        SimpleDriverDataSource(String url, String user, String password) {
            this.url = url;
            this.user = user;
            this.password = password;
        }

        @Override public Connection getConnection() throws java.sql.SQLException {
            return DriverManager.getConnection(url, user, password);
        }
        @Override public Connection getConnection(String u, String p) throws java.sql.SQLException {
            return DriverManager.getConnection(url, u, p);
        }
        @Override public <T> T unwrap(Class<T> iface) throws java.sql.SQLException { throw new java.sql.SQLException("n/a"); }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }
        @Override public void setLogWriter(java.io.PrintWriter out) { }
        @Override public java.io.PrintWriter getLogWriter() { return null; }
        @Override public void setLoginTimeout(int seconds) { }
        @Override public int getLoginTimeout() { return 0; }
        @Override public java.util.logging.Logger getParentLogger() { return java.util.logging.Logger.getGlobal(); }
    }
}
