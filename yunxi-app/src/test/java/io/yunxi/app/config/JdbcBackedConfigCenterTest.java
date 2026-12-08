package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * JdbcBackedConfigCenter 契约测试（MySQL 真相源 + 内存镜像 + 失效广播）。
 *
 * <p>用 H2 MySQL 兼容模式承载 DataSource，验证三类数据（AgentSpec / 租户分配 / 租户定义）
 * 的写入落库、读取走内存镜像、启动加载镜像、跨实例失效广播，以及共享可见性契约。
 */
class JdbcBackedConfigCenterTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    private DataSource dataSource;
    private CrossInstanceEventBus eventBus;
    private JdbcBackedConfigCenter center;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new SimpleDriverDataSource(JDBC_URL, "sa", "");
        // 表结构由部署期 SQL 统一创建；测试用 H2 模拟预建（store/center 自身不建表）。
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
    void registerAgentSpec_persistsToDb_andReadsFromMemoryImage() throws Exception {
        AgentSpec spec = AgentSamples.spec("agent-a");

        center.registerAgentSpec(spec);

        assertEquals(spec, center.getAgentSpec("agent-a"));
        assertTrue(rowCount("yunxi_test_config", "agent_spec", "agent-a") == 1,
                "写入必须落库（真相源），不能只在内存");
        verify(eventBus).publish(any());
    }

    @Test
    void registerAgentSpec_onDuplicate_updatesExistingRow() throws Exception {
        center.registerAgentSpec(AgentSamples.spec("agent-a"));
        AgentSpec updated = AgentSamples.spec("agent-a", "updated-name");

        center.registerAgentSpec(updated);

        assertEquals("updated-name", center.getAgentSpec("agent-a").identity().name());
        assertEquals(1, rowCount("yunxi_test_config", "agent_spec", "agent-a"),
                "重复写入必须覆盖同一行（ON DUPLICATE KEY UPDATE），不能产生两行");
    }

    @Test
    void startupLoadsImageFromDb() throws Exception {
        center.registerAgentSpec(AgentSamples.spec("agent-a"));
        center.registerTenant(Tenant.active("t1", "机构一"));
        center.registerTenantAllocation(new TenantAgentAllocation(
                Map.of("t1", Set.of("agent-a")), Set.of()));

        // 新实例：同一库、空内存镜像
        JdbcBackedConfigCenter reloaded = new JdbcBackedConfigCenter(dataSource, eventBus, "yunxi_test_");

        assertEquals(1, reloaded.listAgentSpecs().size());
        assertEquals(Optional.of(TenantStatus.ACTIVE),
                reloaded.getTenant("t1").map(Tenant::status));
        assertEquals(Set.of("agent-a"),
                reloaded.getTenantAllocation().resolve("t1").orElseThrow());
    }

    @Test
    void registerTenant_persistsStatus_andBroadcastsTenantConfigChanged() throws Exception {
        center.registerTenant(Tenant.active("t1", "机构一"));

        Tenant suspended = center.getTenant("t1").orElseThrow().withStatus(TenantStatus.SUSPENDED);
        center.registerTenant(suspended);

        assertEquals(TenantStatus.SUSPENDED, center.getTenant("t1").orElseThrow().status());
        assertEquals(1, rowCount("yunxi_test_config", "tenant", "t1"));
        verify(eventBus, org.mockito.Mockito.atLeastOnce())
                .publish(org.mockito.ArgumentMatchers.argThat(
                        e -> e.getType() == CrossInstanceEventType.TENANT_CONFIG_CHANGED));
    }

    @Test
    void removeAgentSpec_deletesFromDbAndImage() throws Exception {
        center.registerAgentSpec(AgentSamples.spec("agent-a"));

        center.removeAgentSpec("agent-a");

        assertFalse(center.containsAgentSpec("agent-a"));
        assertEquals(0, rowCount("yunxi_test_config", "agent_spec", "agent-a"));
        assertThrows(IllegalArgumentException.class, () -> center.getAgentSpec("agent-a"));
    }

    @Test
    void isSharedAcrossInstances_alwaysTrue() {
        assertTrue(center.isSharedAcrossInstances(),
                "MySQL 后端写入必须跨实例可见，供 ConfigCenterConsistencyGuardian 判定");
    }

    private int rowCount(String table, String kind, String id) throws SQLException {
        try (Connection c = dataSource.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(
                     "SELECT COUNT(*) FROM " + table + " WHERE kind='" + kind + "' AND item_id='" + id + "'")) {
            rs.next();
            return rs.getInt(1);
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

    /** AgentSpec 测试样本工厂。 */
    private static final class AgentSamples {
        static AgentSpec spec(String agentId) {
            return spec(agentId, agentId);
        }
        static AgentSpec spec(String agentId, String name) {
            return new AgentSpec(
                    new AgentSpec.Identity(agentId, name, "desc"),
                    null, null,
                    new AgentSpec.StateConfig("memory", true),
                    null, null, null, null);
        }
    }
}
