package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.extensions.durable.jdbc.PostgresBackend;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * 真实 PostgreSQL 上的框架原生 {@link PostgresBackend} 验证：schema 初始化、
 * Turn 执行与重启恢复全链路。外部数据库不作为测试套件前置依赖，显式开启方式
 * （连接参数取自 {@code DURABLE_POSTGRES_*} 系统属性或同名环境变量）：
 * <pre>
 *   mvn -o -pl yunxi-app test -Dyunxi.durable.postgres.it=true \
 *       -Dtest=DurablePostgresBackendRealE2eTest -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 * 默认参数对接本机 PostgreSQL（{@code jdbc:postgresql://127.0.0.1:5432/postgres}，
 * 用户 {@code postgres} / 口令 {@code postgres}），可按部署环境显式覆盖。
 */
@EnabledIfSystemProperty(named = "yunxi.durable.postgres.it", matches = "true")
class DurablePostgresBackendRealE2eTest {

    private static final List<String> DURABLE_TABLES = List.of(
            "durable_records", "durable_parts", "durable_work");

    @Test
    void schemaInitializesTurnExecutesAndStateSurvivesRestart() throws Exception {
        String url = property("DURABLE_POSTGRES_URL", "jdbc:postgresql://127.0.0.1:5432/postgres");
        String username = property("DURABLE_POSTGRES_USERNAME", "postgres");
        String password = property("DURABLE_POSTGRES_PASSWORD", "postgres");

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setDriverClassName("org.postgresql.Driver");
        config.setPoolName("yunxi-durable-pg-it");
        config.setMaximumPoolSize(4);

        SessionKey key = new SessionKey("default", "chat-postgres-it");
        ThreadKey thread = new ThreadKey(key, "main");
        try (HikariDataSource dataSource = new HikariDataSource(config)) {
            io.agentscope.durable.SessionBackend backend = PostgresBackend.builder()
                    .dataSource(dataSource)
                    .initializeSchema(true)
                    .build();
            try {
                assertDurableTablesPresent(dataSource);

                String turnId;
                try (DurableRuntime first = runtime(backend)) {
                    first.start();
                    var session = first.createSession(key, "agent-1", DurableJson.value(null));
                    var turn = session.mainThread().submit("initial", "perform turn");
                    awaitSucceeded(turn.turnId(), () ->
                            first.backend().turn(thread, turn.turnId()).status());
                    turnId = turn.turnId();
                }

                try (DurableRuntime second = runtime(backend)) {
                    second.start();
                    assertThat(second.backend().turn(thread, turnId).status())
                            .isEqualTo(TurnStatus.SUCCEEDED);
                }
            } finally {
                backend.close();
            }
        }
    }

    /** 框架 PostgresBackend 必须真实建出三张核心表，而非仅在 mock DataSource 上通过装配。 */
    private static void assertDurableTablesPresent(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT table_name FROM information_schema.tables "
                                + "WHERE table_schema = current_schema()")) {
            try (ResultSet rows = statement.executeQuery()) {
                java.util.Set<String> tables = new java.util.HashSet<>();
                while (rows.next()) {
                    tables.add(rows.getString(1));
                }
                for (String expected : DURABLE_TABLES) {
                    assertThat(tables).contains(expected);
                }
            }
        }
    }

    private DurableRuntime runtime(io.agentscope.durable.SessionBackend backend) {
        return DurableRuntime.builder()
                .backend(backend)
                .resolver(DurableRuntimeConfiguration.HARNESS_NAME,
                        spec -> DurableTestAgents.adapter(DurableTestAgents.scripted(
                                DurableTestAgents.fixed("ok"), new Toolkit())))
                .definitionResolver((key, name) -> new io.agentscope.durable.DurableTypes.ThreadBinding(
                        DurableRuntimeConfiguration.HARNESS_NAME, name,
                        io.agentscope.durable.codec.agentscope.AgentScopeCheckpointCodec.STATE_VERSION))
                .checkpoints(DurableRuntimeConfiguration.HARNESS_NAME,
                        io.agentscope.durable.codec.agentscope.AgentScopeCheckpoints::restore)
                .build();
    }

    private static void awaitSucceeded(String turnId, java.util.function.Supplier<TurnStatus> status)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (status.get() == TurnStatus.SUCCEEDED) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(status.get()).isEqualTo(TurnStatus.SUCCEEDED);
    }

    private static String property(String name, String fallback) {
        String value = System.getProperty(name);
        if (value != null) {
            return value;
        }
        value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
