package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigFragment;
import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import io.yunxi.definition.Tenant;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * ConfigCenter 边界 kind-revision 栅栏契约：所有读方法首行比对版本，所有写方法成功后 bump；
 * 广播完全缺席时，陈旧实例的下一次读仍能从共享库追平（可靠性兜底）。
 */
class JdbcBackedConfigCenterRevisionTest {

    private static final String PREFIX = "yunxi:config:revision:";

    private final Map<String, String> redisVersions = new HashMap<>();
    private ValueOperations<String, String> valueOps;
    private ConfigRevisionGate gate;
    private DataSource ds;
    private JdbcBackedConfigCenter center;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws Exception {
        valueOps = mock(ValueOperations.class);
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

        ds = newDriverDataSource();
        center = new JdbcBackedConfigCenter(ds, null, "yunxi_test_", gate);
    }

    @Test
    void tenantWrite_bumpsTenantVersion_staleInstanceReloadsWithoutBroadcast() {
        JdbcBackedConfigCenter other = new JdbcBackedConfigCenter(ds, null, "yunxi_test_", gate);
        assertThat(other.getTenant("t1")).isEmpty();

        center.registerTenant(Tenant.active("t1", "机构一"));
        assertThat(redisVersions.get(PREFIX + "tenant")).isEqualTo("1");
        assertThat(redisVersions.get(PREFIX + "agent")).isNull();

        // 未触发任何失效广播：下一次读靠版本栅栏追平
        assertThat(other.getTenant("t1")).isPresent();
    }

    @Test
    void agentWrite_bumpsAgentVersion_staleInstanceReloadsWithoutBroadcast() {
        JdbcBackedConfigCenter other = new JdbcBackedConfigCenter(ds, null, "yunxi_test_", gate);
        assertThat(other.containsAgentSpec("spec-1")).isFalse();

        center.registerAgentSpec(spec("spec-1"));
        assertThat(redisVersions.get(PREFIX + "agent")).isEqualTo("1");
        assertThat(redisVersions.get(PREFIX + "tenant")).isNull();

        assertThat(other.containsAgentSpec("spec-1")).isTrue();
    }

    @Test
    void allPublicReadMethods_consultRevisionGate() {
        List<Case> cases = List.of(
                new Case("getFragment", "agent", () -> ignore(() -> center.getFragment("missing"))),
                new Case("getAgentSpec", "agent", () -> ignore(() -> center.getAgentSpec("missing"))),
                new Case("listAgentSpecs", "agent", center::listAgentSpecs),
                new Case("containsAgentSpec", "agent", () -> center.containsAgentSpec("missing")),
                new Case("findRuntimeAgent", "agent", () -> center.findRuntimeAgent("missing")),
                new Case("listRuntimeAgents", "agent", center::listRuntimeAgents),
                new Case("listRuntimeAgentVersions", "agent", () -> center.listRuntimeAgentVersions("missing")),
                new Case("getTenantAllocation", "tenant", center::getTenantAllocation),
                new Case("getTenant", "tenant", () -> center.getTenant("missing")),
                new Case("listTenants", "tenant", center::listTenants),
                new Case("getApplication", "tenant", () -> center.getApplication("missing")),
                new Case("listApplications", "tenant", center::listApplications),
                new Case("getCredential", "tenant", () -> center.getCredential("missing", "missing")),
                new Case("listCredentials", "tenant", () -> center.listCredentials("missing")),
                new Case("getIdentityLink", "tenant", () -> center.getIdentityLink("t", "c", "u")),
                new Case("listIdentityLinks", "tenant", center::listIdentityLinks),
                new Case("getCallerPolicy", "tenant", () -> center.getCallerPolicy("t", "s")),
                new Case("listCallerPolicies", "tenant", center::listCallerPolicies));

        for (Case c : cases) {
            clearInvocations(valueOps);
            c.action().run();
            verify(valueOps).get(PREFIX + c.group());
        }
        assertThat(cases).hasSize(18);
    }

    @Test
    void allPublicWriteMethods_bumpRevisionGate() {
        List<Case> cases = List.of(
                new Case("registerFragment", "agent", () -> center.registerFragment(
                        new ConfigFragment("f-1", "model", Map.of()))),
                new Case("registerAgentSpec", "agent", () -> center.registerAgentSpec(spec("spec-1"))),
                new Case("removeAgentSpec", "agent", () -> center.removeAgentSpec("spec-1")),
                new Case("registerRuntimeAgent", "agent", () -> center.registerRuntimeAgent(
                        new RuntimeAgentDefinition("runtime.t.a", spec("runtime.t.a"),
                                RuntimeAgentDefinition.Status.DRAFT,
                                RuntimeAgentDefinition.Source.ONLINE_CREATED, "admin", "t", 1,
                                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null))),
                new Case("registerRuntimeAgentVersion", "agent", () -> center.registerRuntimeAgentVersion(
                        new RuntimeAgentVersion("runtime.t.a", 1, spec("runtime.t.a"),
                                RuntimeAgentDefinition.Status.DRAFT, "admin",
                                "2026-01-01T00:00:00Z", "note", null))),
                new Case("removeRuntimeAgent", "agent", () -> center.removeRuntimeAgent("runtime.t.a")),
                new Case("registerTenantAllocation", "tenant", () -> center.registerTenantAllocation(
                        new TenantAgentAllocation(Map.of(), Set.of()))),
                new Case("registerTenant", "tenant", () -> center.registerTenant(Tenant.active("t1", "n"))),
                new Case("registerApplication", "tenant", () -> center.registerApplication(
                        RegisteredApplication.active("app-1", "t1"))),
                new Case("registerCredential", "tenant", () -> center.registerCredential(
                        ApplicationCredential.active("app-1", "key-1", "pref", "hash"))),
                new Case("registerCredentialIfAbsent", "tenant", () -> center.registerCredentialIfAbsent(
                        ApplicationCredential.active("app-1", "key-2", "pref", "hash"))),
                new Case("removeCredential", "tenant", () -> center.removeCredential("app-1", "key-1")),
                new Case("registerIdentityLink", "tenant", () -> center.registerIdentityLink(
                        new IdentityLink("t1", "dingtalk", "ext", "user-1", null, null, 1L))),
                new Case("removeIdentityLink", "tenant", () -> center.removeIdentityLink("t1", "dingtalk", "ext")),
                new Case("registerCallerPolicy", "tenant", () -> center.registerCallerPolicy(
                        new CallerPolicy("t1", "scope", List.of(), List.of(), List.of(), null))),
                new Case("removeCallerPolicy", "tenant", () -> center.removeCallerPolicy("t1", "scope")));

        for (Case c : cases) {
            clearInvocations(valueOps);
            c.action().run();
            verify(valueOps).increment(PREFIX + c.group());
        }
        assertThat(cases).hasSize(16);
    }

    /** 读方法覆盖了全部 18 个数据读；isSharedAcrossInstances 是静态能力声明，不读存储数据，不纳入。 */
    private record Case(String name, String group, Runnable action) {
    }

    private static void ignore(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            // 读方法对缺失键抛 IllegalArgumentException；版本栅栏调用发生在抛错之前，已可验证。
        }
    }

    private static AgentSpec spec(String agentId) {
        return new AgentSpec(new AgentSpec.Identity(agentId, agentId, "desc"), null, null,
                new AgentSpec.StateConfig("memory", true), null, null, null, null);
    }

    private static DataSource newDriverDataSource() {
        String url = "jdbc:postgresql://127.0.0.1:5432/yunxi_test_config";
        DataSource ds = new SimpleDriverDataSource(url, "postgres", "postgres");
        try (Connection c = ds.getConnection(); java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config ("
                    + "kind VARCHAR(64) NOT NULL, item_id VARCHAR(255) NOT NULL, "
                    + "payload TEXT NOT NULL, updated_at VARCHAR(64) NOT NULL, "
                    + "PRIMARY KEY (kind, item_id))");
            st.execute("DELETE FROM yunxi_test_config");
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_test_config_change_log ("
                    + "seq BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL)");
            st.execute("DELETE FROM yunxi_test_config_change_log");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        return ds;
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
