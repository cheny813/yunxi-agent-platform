package io.yunxi.app.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.observability.AuditEvent;
import io.yunxi.runtime.jev.JevDecisionRow;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.type.InstantTypeHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 把 JEV 判定审计事件写入 MySQL 的 yunxi_jev_decision 表（MyBatis 实现）。
 *
 * <p>SQL 全在 JevDecisionMapper.xml，表结构由部署期 SQL 脚本创建；本类只写不建表。
 * 使用 MyBatis 核心 API（不引 starter），复用平台 DataSource，不改变数据源拓扑。
 * fail-open：落库失败只 WARN，不影响审计主出口与业务调用。
 */
public final class JdbcJevDecisionWriter {

    /** 落库失败告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JdbcJevDecisionWriter.class);

    /** MyBatis 会话工厂：复用平台 DataSource。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** JSON 序列化器：序列化 scores 字段。 */
    private final ObjectMapper mapper;

    /** 构造写入器；表须由部署期 SQL 脚本预建。 */
    public JdbcJevDecisionWriter(DataSource dataSource, ObjectMapper mapper) {
        Objects.requireNonNull(dataSource, "dataSource");
        this.mapper = mapper;
        Environment environment = new Environment(
                "yunxi-jev-decision", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.getTypeHandlerRegistry().register(Instant.class, InstantTypeHandler.class);
        configuration.addMapper(JevDecisionMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 写入一条判定记录；序列化或数据库异常只 WARN，不抛出。 */
    public void write(AuditEvent event) {
        try {
            Map<String, Object> payload = event.payload() == null ? Map.of() : event.payload();
            String ids = extractIds(payload);
            String scores = serialize(payload.get("scores"));
            JevDecisionRow row = JevDecisionRow.from(event, ids, scores);
            try (SqlSession session = sqlSessionFactory.openSession(true)) {
                session.getMapper(JevDecisionMapper.class).insert(row);
            }
        } catch (JsonProcessingException e) {
            log.warn("[JEV决策] 分数序列化失败，跳过落库: {}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[JEV决策] 落库失败，fail-open 跳过: {}", e.getMessage());
        }
    }

    /** 从 payload 取判定 ID：优先 hazard_or_metric，否则 hazards，均无返回 null。 */
    private String extractIds(Map<String, Object> payload) {
        Object ids = payload.get("hazard_or_metric");
        if (ids != null) {
            return String.valueOf(ids);
        }
        Object list = payload.get("hazards");
        return list == null ? null : String.valueOf(list);
    }

    /** 序列化 scores：null 返回空 JSON 对象 "{}"。 */
    private String serialize(Object value) throws JsonProcessingException {
        return value == null ? "{}" : mapper.writeValueAsString(value);
    }
}
