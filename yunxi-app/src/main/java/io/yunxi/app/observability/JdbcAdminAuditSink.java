package io.yunxi.app.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditQuery;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * 管理操作审计的 MySQL 落库出口（append-only）。
 *
 * <p>表由部署期 SQL 脚本创建，本类只写不建表；复用平台 DataSource，MyBatis 核心 API 无 starter。
 * 落库失败 fail-observable（WARN 且计数），不静默丢弃、不影响业务调用。</p>
 */
public final class JdbcAdminAuditSink implements AdminAuditSink, AutoCloseable {

    /** 审计落库失败告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JdbcAdminAuditSink.class);
    /** 表名安全白名单正则：只允许字母/数字/下划线且首字符非数字，防 SQL 注入。 */
    private static final Pattern SAFE_TABLE = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    /** MyBatis 会话工厂：复用平台 DataSource。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** JSON 序列化器：把 payload 序列化为 JSON 字符串。 */
    private final ObjectMapper mapper;
    /** 目标审计表名（构造时已白名单校验）。 */
    private final String table;

    /** 基于数据源、序列化器与已校验表名构造落库出口。 */
    public JdbcAdminAuditSink(DataSource dataSource, ObjectMapper mapper, String table) {
        Objects.requireNonNull(dataSource, "dataSource");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        if (table == null || !SAFE_TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("非法审计表名（只允许字母/数字/下划线，首字符非数字）: " + table);
        }
        this.table = table;
        Environment environment = new Environment(
                "yunxi-admin-audit", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(AdminAuditMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 序列化 payload 并写入审计表；序列化/落库失败仅 WARN，不中断业务。 */
    @Override
    public void emit(AdminAuditEvent event) {
        try {
            String payloadJson = mapper.writeValueAsString(event.payload());
            try (SqlSession session = sqlSessionFactory.openSession(true)) {
                session.getMapper(AdminAuditMapper.class).insert(table, AdminAuditRow.from(event, payloadJson));
            }
        } catch (JsonProcessingException e) {
            log.warn("[管理审计] payload 序列化失败，事件丢弃: {}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[管理审计] 落库失败，事件丢弃: {}", e.getMessage());
        }
    }

    /** 按租户 + 可选条件分页查询，失败 fail-observable（WARN + 返回空），不中断管理端请求。 */
    @Override
    public List<AdminAuditEvent> query(AdminAuditQuery query) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            List<AdminAuditRow> rows = session.getMapper(AdminAuditMapper.class).query(table, query);
            List<AdminAuditEvent> events = new ArrayList<>(rows.size());
            for (AdminAuditRow row : rows) {
                Map<String, Object> payload = parsePayload(row.payloadJson());
                events.add(new AdminAuditEvent(
                        Instant.parse(row.eventAt()), row.operator(), row.tenantId(),
                        row.action(), row.target(), row.outcome(), payload));
            }
            return events;
        } catch (RuntimeException e) {
            log.warn("[管理审计] 查询失败，返回空: tenant={}: {}", query.tenantId(), e.getMessage());
            return List.of();
        }
    }

    /** payload JSON 反序列化；失败 WARN 并降级为空 map，不让单条坏数据阻断整个查询。 */
    private Map<String, Object> parsePayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            log.warn("[管理审计] payload 反序列化失败，降级为空: {}", e.getMessage());
            return Map.of();
        }
    }

    /** 无需额外关闭：SqlSessionFactory 不持有外部连接池（DataSource 由 Spring 管理）。 */
    @Override
    public void close() {
        // SqlSessionFactory 不持有外部连接池（DataSource 由 Spring 管理），无需额外关闭。
    }
}
