package io.yunxi.app.diagnosis;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 诊断快照 Mapper XML 契约与 H2 持久化往返测试。 */
class DiagnosisStoreTest {

    private JdbcDataSource ds;
    private DiagnosisStore store;

    @BeforeEach
    void setUp() throws Exception {
        ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:diag-store-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE yunxi_diagnosis_record ("
                    + "trace_id VARCHAR(128) NOT NULL, tenant_id VARCHAR(128) NOT NULL, "
                    + "mode VARCHAR(32) NOT NULL, result_json TEXT NOT NULL, "
                    + "model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "input_tokens BIGINT NOT NULL DEFAULT 0, output_tokens BIGINT NOT NULL DEFAULT 0, "
                    + "cost_micros BIGINT NOT NULL DEFAULT 0, trace_hash VARCHAR(64) NOT NULL DEFAULT '', "
                    + "operator VARCHAR(128) NOT NULL DEFAULT '', created_at VARCHAR(40) NOT NULL, "
                    + "PRIMARY KEY (trace_id, tenant_id))");
        }
        store = new DiagnosisStore(ds, "yunxi_diagnosis_record");

        Configuration configuration = new Configuration(new Environment(
                "diag-xml-test", new JdbcTransactionFactory(), ds));
        configuration.addMapper(DiagnosisStoreMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);
        org.assertj.core.api.Assertions.assertThat(configuration.hasStatement(
                "io.yunxi.app.diagnosis.DiagnosisStoreMapper.insert")).isTrue();
        org.assertj.core.api.Assertions.assertThat(configuration.hasStatement(
                "io.yunxi.app.diagnosis.DiagnosisStoreMapper.deleteById")).isTrue();
        org.assertj.core.api.Assertions.assertThat(configuration.hasStatement(
                "io.yunxi.app.diagnosis.DiagnosisStoreMapper.findById")).isTrue();
        org.assertj.core.api.Assertions.assertThat(configuration.hasStatement(
                "io.yunxi.app.diagnosis.DiagnosisStoreMapper.findByTraceIds")).isTrue();
        for (Method method : DiagnosisStoreMapper.class.getDeclaredMethods()) {
            org.assertj.core.api.Assertions.assertThat(method.getAnnotations()).isEmpty();
        }
    }

    @Test
    void upsertFindAndBatchSummariesRoundTrip() {
        DiagnosisStoreRow row1 = new DiagnosisStoreRow("trace-a", "t1", "LLM_ASSISTED", "{\"k\":1}",
                "model-x", 100, 50, 30L, "hash-1", "admin", "2026-12-31T00:00:00Z");
        DiagnosisStoreRow row2 = new DiagnosisStoreRow("trace-b", "t1", "RULE_ONLY", "{\"k\":2}",
                "", 0, 0, 0L, "hash-2", "admin", "2026-12-31T00:01:00Z");
        DiagnosisStoreRow otherTenant = new DiagnosisStoreRow("trace-a", "t2", "RULE_ONLY", "{}",
                "", 0, 0, 0L, "hash-other", "admin", "2026-12-31T00:02:00Z");
        store.upsert(row1);
        store.upsert(row2);
        store.upsert(otherTenant);
        store.upsert(new DiagnosisStoreRow("trace-a", "t1", "LLM_ASSISTED", "{\"k\":3}",
                "model-y", 120, 60, 40L, "hash-3", "admin", "2026-12-31T00:03:00Z"));

        DiagnosisStoreRow loaded = store.find("trace-a", "t1");
        assertThat(loaded.resultJson()).isEqualTo("{\"k\":3}");
        assertThat(loaded.costMicros()).isEqualTo(40L);
        assertThat(store.find("trace-a", "t2")).isNotNull();
        assertThat(store.find("trace-a", "t3")).isNull();

        List<DiagnosisStoreRow> summaries = store.findSummaries("t1", List.of("trace-a", "trace-b", "missing"));
        assertThat(summaries).hasSize(2);
        assertThat(store.findSummaries("t1", List.of())).isEmpty();
    }
}
