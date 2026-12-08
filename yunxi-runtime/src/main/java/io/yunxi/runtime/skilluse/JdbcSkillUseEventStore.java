package io.yunxi.runtime.skilluse;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/**
 * 技能使用事件存储（MyBatis 实现）——技能使用统计的单一真相源。
 *
 * <p>所有 SQL 在 SkillUseEventMapper.xml，本类只组织参数与结果映射；
 * 表结构由部署期 SQL 创建，本类不建表。使用 MyBatis 核心 API（不引 starter），
 * 数据源由外部注入，复用调用方传入的连接池。
 */
public class JdbcSkillUseEventStore implements SkillUseEventStore {

    /** MyBatis 会话工厂，由外部注入的数据源构建，复用调用方传入的连接池。 */
    private final SqlSessionFactory sqlSessionFactory;

    /** 构造：基于外部注入的 DataSource 建 SqlSessionFactory（复用调用方传入的连接池）。 */
    public JdbcSkillUseEventStore(DataSource dataSource) {
        Objects.requireNonNull(dataSource, "dataSource");
        Environment environment = new Environment(
                "yunxi-skill-use", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SkillUseEventMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 记录一条技能使用事件：时间缺省取当前时刻，事件类型以枚举名入库。 */
    @Override
    public void record(SkillUseEvent event) {
        Instant at = event.occurredAt() != null ? event.occurredAt() : Instant.now();
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(SkillUseEventMapper.class).insert(
                    event.skill(), event.tenantId(), event.userId(),
                    event.eventType().name(), Timestamp.from(at));
        }
    }

    /** 按技能名批量聚合统计：把 mapper 返回的数据库行映射为 SkillUsageStats，key 为技能名。 */
    @Override
    public Map<String, SkillUsageStats> statsFor(Collection<String> skills) {
        if (skills == null || skills.isEmpty()) {
            return Map.of();
        }
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            Map<String, SkillUsageStats> result = new HashMap<>();
            for (SkillUsageRow row : session.getMapper(SkillUseEventMapper.class).statsFor(skills)) {
                Timestamp last = row.getLastUsedAt();
                result.put(row.getSkill(), new SkillUsageStats(
                        row.getSkill(),
                        row.getUseCount(),
                        row.getDistinctUsers(),
                        last != null ? last.toInstant() : null));
            }
            return result;
        }
    }
}
