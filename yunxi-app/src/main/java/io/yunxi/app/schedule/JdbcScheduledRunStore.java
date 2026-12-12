package io.yunxi.app.schedule;

import io.yunxi.observability.ScheduledRunQuery;
import io.yunxi.observability.ScheduledRunRecord;
import io.yunxi.observability.ScheduledRunStore;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 调度执行记录的 MySQL 落库存储（append-only）。
 *
 * <p>表由部署期 SQL 脚本创建，本类只写不建表；复用平台 DataSource，MyBatis 核心 API 无 starter。
 * 落库失败 fail-observable（WARN），不静默丢弃、不影响调度执行。</p>
 */
public final class JdbcScheduledRunStore implements ScheduledRunStore, AutoCloseable {

    /** 落库失败告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JdbcScheduledRunStore.class);
    /** 表名安全白名单正则：只允许字母/数字/下划线且首字符非数字，防 SQL 注入。 */
    private static final Pattern SAFE_TABLE = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    /** 保留期清理单批行数：分批删除避免大表全量 DELETE 的长事务与长锁。 */
    static final int PURGE_BATCH_SIZE = 500;

    /** MyBatis 会话工厂：复用平台 DataSource。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** 目标调度执行记录表名（构造时已白名单校验）。 */
    private final String table;

    /** 基于数据源与已校验表名构造落库存储。 */
    public JdbcScheduledRunStore(DataSource dataSource, String table) {
        Objects.requireNonNull(dataSource, "dataSource");
        if (table == null || !SAFE_TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException(
                    "非法调度执行记录表名（只允许字母/数字/下划线，首字符非数字）: " + table);
        }
        this.table = table;
        Environment environment = new Environment(
                "yunxi-scheduled-runs", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(ScheduledRunMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 写入一条执行记录；落库失败 fail-observable（WARN），不中断调度执行。 */
    @Override
    public void record(ScheduledRunRecord record) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(ScheduledRunMapper.class).insert(table, ScheduledRunRow.from(record));
        } catch (RuntimeException e) {
            log.warn("[调度记录] 落库失败: agent={} tenant={} 原因={}",
                    record.agentId(), record.tenantId(), e.getMessage());
        }
    }

    /** 按租户分页查询；查询失败 fail-observable（WARN + 返回空），不中断管理端请求。 */
    @Override
    public List<ScheduledRunRecord> query(ScheduledRunQuery query) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(ScheduledRunMapper.class).query(table, query).stream()
                    .map(ScheduledRunRow::toRecord)
                    .toList();
        } catch (RuntimeException e) {
            log.warn("[调度记录] 查询失败，返回空: tenant={}: {}", query.tenantId(), e.getMessage());
            return List.of();
        }
    }

    /** 保留期清理：分批删除终态早于截止时刻的记录（截止时刻定宽格式化，与落库列字典序可比），
     *  返回删除总行数；失败 fail-observable（WARN + 返回 0），不影响调度执行。 */
    @Override
    public int purgeOlderThan(java.time.Instant cutoff) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            ScheduledRunMapper mapper = session.getMapper(ScheduledRunMapper.class);
            String cutoffText = io.yunxi.observability.IsoTimestamps.fixedWidth(cutoff);
            int removed = 0;
            int batch;
            do {
                batch = mapper.purgeBefore(table, cutoffText, PURGE_BATCH_SIZE);
                removed += batch;
            } while (batch == PURGE_BATCH_SIZE);
            return removed;
        } catch (RuntimeException e) {
            log.warn("[调度记录] 保留期清理失败: cutoff={} 原因={}", cutoff, e.getMessage());
            return 0;
        }
    }

    /** 无需额外关闭：SqlSessionFactory 不持有外部连接池（DataSource 由 Spring 管理）。 */
    @Override
    public void close() {
        // SqlSessionFactory 不持有外部连接池（DataSource 由 Spring 管理），无需额外关闭。
    }
}
