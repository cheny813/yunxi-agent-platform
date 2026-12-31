package io.yunxi.app.diagnosis;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/** 诊断快照存储：复用平台 PostgreSQL DataSource，MyBatis 核心 API 无 starter，表名白名单校验。 */
public class DiagnosisStore {

    private static final Pattern SAFE_TABLE = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private final String table;
    private final SqlSessionFactory sqlSessionFactory;

    public DiagnosisStore(DataSource dataSource, String table) {
        if (table == null || !SAFE_TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("invalid diagnosis table name: " + table);
        }
        this.table = table;
        Objects.requireNonNull(dataSource, "dataSource");
        Environment environment = new Environment("yunxi-diagnosis-store",
                new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(DiagnosisStoreMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 行级幂等覆盖：显式本地事务内先按复合主键删除再插入，跨 PG 与 H2 方言一致且原子提交。 */
    public void upsert(DiagnosisStoreRow row) {
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            try {
                DiagnosisStoreMapper mapper = session.getMapper(DiagnosisStoreMapper.class);
                mapper.deleteById(table, row.traceId(), row.tenantId());
                mapper.insert(table, row);
                session.commit();
            } catch (RuntimeException e) {
                session.rollback();
                throw e;
            }
        }
    }

    public DiagnosisStoreRow find(String traceId, String tenantId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(DiagnosisStoreMapper.class).findById(table, traceId, tenantId);
        }
    }

    /** 按租户 + 当前页 traceIds 批量查询诊断快照；tenantId 强制过滤，空列表直接返回空。 */
    public List<DiagnosisStoreRow> findSummaries(String tenantId, List<String> traceIds) {
        if (traceIds == null || traceIds.isEmpty()) {
            return List.of();
        }
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(DiagnosisStoreMapper.class)
                    .findByTraceIds(table, tenantId, traceIds);
        }
    }
}
