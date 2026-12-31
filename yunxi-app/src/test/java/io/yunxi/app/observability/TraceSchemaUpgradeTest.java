package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

/** 部署期轨迹与诊断 DDL 对存量旧表幂等升级测试（索引在补列之后，可重复执行）。 */
class TraceSchemaUpgradeTest {

    @Test
    void legacyTraceTableUpgradeAndDiagnosisCreateAreIdempotent() throws Exception {
        Path script = Files.exists(Path.of("..", "deploy", "infra", "init", "trace-schema.sql"))
                ? Path.of("..", "deploy", "infra", "init", "trace-schema.sql")
                : Path.of("deploy", "infra", "init", "trace-schema.sql");
        String sql = Files.readString(script);
        String alterBlock = sql.substring(sql.indexOf("ALTER TABLE yunxi_trace"));
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String rawLine : alterBlock.split("\\R")) {
            String line = rawLine.strip();
            if (line.startsWith("--")) continue;
            current.append(line).append(' ');
            if (line.endsWith(";")) {
                statements.add(current.toString().replace(";", "").strip());
                current.setLength(0);
            }
        }

        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:trace-ddl-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE yunxi_trace ("
                    + "trace_id VARCHAR(128) NOT NULL, tenant_id VARCHAR(128) NOT NULL, "
                    + "user_id VARCHAR(255) NOT NULL, session_id VARCHAR(255) NOT NULL, "
                    + "created_at VARCHAR(40) NOT NULL, spans_json TEXT NOT NULL, "
                    + "span_count INT NOT NULL, PRIMARY KEY (trace_id))");

            for (String stmt : statements) {
                s.execute(stmt);
            }
            for (String stmt : statements) {
                s.execute(stmt);
            }

            try (ResultSet rs = s.executeQuery(
                    "SELECT status, error_count, duration_ms FROM yunxi_trace LIMIT 1")) {
                // 无数据时结果集为空但列存在，元数据校验列名可读
            }
            ResultSet meta = s.executeQuery("SELECT status, error_count, duration_ms, root_error, entry_name, source "
                    + "FROM yunxi_trace LIMIT 1");
            assertThat(meta.getMetaData().getColumnName(1)).isEqualToIgnoringCase("STATUS");
            meta.close();
            ResultSet diag = s.executeQuery("SELECT trace_id, result_json, trace_hash FROM yunxi_diagnosis_record LIMIT 1");
            assertThat(diag.getMetaData().getColumnCount()).isEqualTo(3);
            diag.close();
        }
    }
}
