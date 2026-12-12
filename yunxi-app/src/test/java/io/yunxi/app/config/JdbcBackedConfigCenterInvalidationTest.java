package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;

/**
 * JdbcBackedConfigCenter 跨实例失效端到端（共享 PostgreSQL + pub/sub 信号）。
 *
 * <p>模拟两个实例共享同一库：实例 A 写租户状态 → 广播失效信号 → 实例 B 的订阅处理器
 * 从库重读镜像 → B 看到 A 的写入。证明内存镜像是读缓存而非第二份真相。</p>
 */
class JdbcBackedConfigCenterInvalidationTest {

    private static final String JDBC_URL =
            "jdbc:postgresql://127.0.0.1:5432/yunxi_test_config";

    @Test
    void tenantStateChangeOnInstanceA_isVisibleOnInstanceBAfterInvalidation() throws Exception {
        DataSource ds = newDriverDataSource();
        Map<CrossInstanceEventType, Consumer<io.yunxi.fabric.CrossInstanceEvent>> handlers = new HashMap<>();
        CrossInstanceEventBus bus = mock(CrossInstanceEventBus.class);
        doAnswer(inv -> {
            CrossInstanceEventType type = inv.getArgument(0);
            Consumer<io.yunxi.fabric.CrossInstanceEvent> handler = inv.getArgument(1);
            handlers.put(type, handler);
            return (Disposable) () -> {};
        }).when(bus).subscribe(any(CrossInstanceEventType.class), any());

        JdbcBackedConfigCenter instanceA = new JdbcBackedConfigCenter(ds, bus, "yunxi_test_");
        JdbcBackedConfigCenter instanceB = new JdbcBackedConfigCenter(ds, bus, "yunxi_test_");
        instanceB.subscribeInvalidation();

        // 初始：B 的镜像为空
        assertFalse(instanceB.getTenant("t1").isPresent());

        // 实例 A 写入 ACTIVE 租户（写库 + 广播）
        instanceA.registerTenant(Tenant.active("t1", "机构一"));
        assertTrue(handlers.containsKey(CrossInstanceEventType.TENANT_CONFIG_CHANGED));

        // B 收到失效信号 → 重读共享库 → 看到 A 的写入
        handlers.get(CrossInstanceEventType.TENANT_CONFIG_CHANGED).accept(null);
        Optional<Tenant> onB = instanceB.getTenant("t1");
        assertTrue(onB.isPresent(), "失效后 B 必须从共享库重读到 A 的写入");
        assertEquals(TenantStatus.ACTIVE, onB.orElseThrow().status());

        // A 停用租户 → B 再失效 → B 看到 SUSPENDED（热路径状态更新闭环）
        instanceA.registerTenant(onB.orElseThrow().withStatus(TenantStatus.SUSPENDED));
        handlers.get(CrossInstanceEventType.TENANT_CONFIG_CHANGED).accept(null);
        assertEquals(TenantStatus.SUSPENDED, instanceB.getTenant("t1").orElseThrow().status());
    }

    @Test
    void removedSpec_disappearsFromOtherInstanceImageAfterInvalidation() throws Exception {
        DataSource ds = newDriverDataSource();
        Map<CrossInstanceEventType, Consumer<io.yunxi.fabric.CrossInstanceEvent>> handlers = new HashMap<>();
        CrossInstanceEventBus bus = mock(CrossInstanceEventBus.class);
        doAnswer(inv -> {
            handlers.put(inv.getArgument(0), inv.getArgument(1));
            return (Disposable) () -> {};
        }).when(bus).subscribe(any(CrossInstanceEventType.class), any());

        JdbcBackedConfigCenter instanceA = new JdbcBackedConfigCenter(ds, bus, "yunxi_test_");
        JdbcBackedConfigCenter instanceB = new JdbcBackedConfigCenter(ds, bus, "yunxi_test_");
        instanceB.subscribeInvalidation();

        instanceA.registerAgentSpec(TestSpecs.spec("remove-cross-instance"));
        handlers.get(CrossInstanceEventType.AGENT_DEF_CHANGED).accept(null);
        assertTrue(instanceB.containsAgentSpec("remove-cross-instance"));

        instanceA.removeAgentSpec("remove-cross-instance");
        handlers.get(CrossInstanceEventType.AGENT_DEF_CHANGED).accept(null);
        assertFalse(instanceB.containsAgentSpec("remove-cross-instance"),
                "删除必须跨实例同步；只 put 不 remove 会让已删定义在被转发时仍被当作存在");
    }

    /** AgentSpec 测试样本。 */
    private static final class TestSpecs {
        static AgentSpec spec(String agentId) {
            return new AgentSpec(
                    new AgentSpec.Identity(agentId, agentId, "desc"),
                    null, null,
                    new AgentSpec.StateConfig("memory", true),
                    null, null, null, null);
        }
    }

    /** 建 Postgres 数据源并模拟部署期 SQL 预建配置表（ConfigCenter 自身不建表）。 */
    private static DataSource newDriverDataSource() throws Exception {
        DataSource ds = new SimpleDriverDataSource(JDBC_URL, "postgres", "postgres");
        try (java.sql.Connection c = ds.getConnection(); java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config_change_log ("
                    + "seq BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
            st.execute("DELETE FROM yunxi_test_config");
            st.execute("DELETE FROM yunxi_test_config_change_log");
        }
        return ds;
    }

    /** 极简 DataSource（直连 Postgres 测试库）。 */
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
