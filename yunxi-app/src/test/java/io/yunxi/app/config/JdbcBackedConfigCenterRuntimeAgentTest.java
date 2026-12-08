package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * JdbcBackedConfigCenter 在线创建定义契约：head 落库 + 镜像读取 + 最新胜出覆盖 +
 * 启动期加载（与发布包 agent_spec 分属不同 kind，物理隔离）+ 历史行只追加 + 移除连带历史，
 * 跨实例失效广播复用 AGENT_DEF_CHANGED。
 */
class JdbcBackedConfigCenterRuntimeAgentTest {

    private static final String JDBC_URL =
            "jdbc:h2:mem:config-center-runtime-agent-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String AGENT_ID = "runtime:t1:helper";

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
    void registerRuntimeAgent_persistsToDb_readsFromImage_broadcastsAgentDefChanged() {
        center.registerRuntimeAgent(definition(RuntimeAgentDefinition.Status.DRAFT, 0));

        assertEquals(Optional.of(RuntimeAgentDefinition.Status.DRAFT),
                center.findRuntimeAgent(AGENT_ID).map(RuntimeAgentDefinition::status));
        assertTrue(rowCount("yunxi_test_config", "runtime_agent", AGENT_ID) == 1,
                "在线定义必须落库（真相源），不能只在内存");
        verify(eventBus, atLeastOnce()).publish(org.mockito.ArgumentMatchers.argThat(
                e -> e.getType() == CrossInstanceEventType.AGENT_DEF_CHANGED));
    }

    @Test
    void registerRuntimeAgent_onDuplicate_latestWinsSingleRow() {
        center.registerRuntimeAgent(definition(RuntimeAgentDefinition.Status.DRAFT, 0));
        center.registerRuntimeAgent(definition(RuntimeAgentDefinition.Status.PUBLISHED, 1));

        assertEquals(RuntimeAgentDefinition.Status.PUBLISHED,
                center.findRuntimeAgent(AGENT_ID).orElseThrow().status(), "同键覆盖最新胜出");
        assertTrue(rowCount("yunxi_test_config", "runtime_agent", AGENT_ID) == 1,
                "同键重复写入必须覆盖同一行");
    }

    @Test
    void startupLoadsRuntimeAgentsFromDb() {
        center.registerRuntimeAgent(definition(RuntimeAgentDefinition.Status.PUBLISHED, 1));

        JdbcBackedConfigCenter reloaded = new JdbcBackedConfigCenter(dataSource, eventBus, "yunxi_test_");

        assertEquals(1, reloaded.listRuntimeAgents().size());
        assertEquals(1, reloaded.findRuntimeAgent(AGENT_ID).orElseThrow().version());
    }

    @Test
    void versionsAppendOnly_andListInAscendingOrder() {
        center.registerRuntimeAgentVersion(version(2, "第二条"));
        center.registerRuntimeAgentVersion(version(1, "第一条"));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> center.registerRuntimeAgentVersion(version(1, "重复写入")),
                "版本历史只追加，不覆盖：同版本号重复写入必须拒绝");
        assertTrue(e.getMessage().contains("runtime:t1:helper:v1"));
        List<RuntimeAgentVersion> versions = center.listRuntimeAgentVersions(AGENT_ID);
        assertEquals(List.of(1, 2), versions.stream().map(RuntimeAgentVersion::version).toList(),
                "历史行按版本号升序返回");
    }

    @Test
    void removeRuntimeAgent_deletesHeadAndAllHistoryRows() {
        center.registerRuntimeAgent(definition(RuntimeAgentDefinition.Status.PUBLISHED, 1));
        center.registerRuntimeAgentVersion(version(1, "首次发布"));

        center.removeRuntimeAgent(AGENT_ID);

        assertTrue(center.findRuntimeAgent(AGENT_ID).isEmpty());
        assertTrue(center.listRuntimeAgentVersions(AGENT_ID).isEmpty(), "移除须连带清除全部版本历史");
        assertTrue(rowCount("yunxi_test_config", "runtime_agent", AGENT_ID) == 0);
        assertTrue(rowCount("yunxi_test_config", "runtime_agent_version", AGENT_ID + ":v1") == 0);
        verify(eventBus, atLeastOnce()).publish(org.mockito.ArgumentMatchers.argThat(
                e -> e.getType() == CrossInstanceEventType.AGENT_DEF_CHANGED));
    }

    private AgentSpec spec() {
        return new AgentSpec(
                new AgentSpec.Identity(AGENT_ID, "在线助手", "派生职责描述"),
                null, null, null,
                new AgentSpec.PermissionConfig(null, null, List.of("tool1"), null),
                null, null, null, null, null);
    }

    private RuntimeAgentDefinition definition(RuntimeAgentDefinition.Status status, int version) {
        return new RuntimeAgentDefinition(
                AGENT_ID, spec(), status, RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "t1", version, "2026-12-03T00:00:00Z", "2026-12-03T00:00:00Z");
    }

    private RuntimeAgentVersion version(int version, String note) {
        return new RuntimeAgentVersion(
                AGENT_ID, version, spec(), RuntimeAgentDefinition.Status.PUBLISHED,
                "admin-1", "2026-12-03T00:00:00Z", note);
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

    /** 极简 DataSource：每次返回新连接，供 H2 内存库测试（与调用者策略测试同基建）。 */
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
