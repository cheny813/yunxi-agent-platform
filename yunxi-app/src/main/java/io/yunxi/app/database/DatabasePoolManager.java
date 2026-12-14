package io.yunxi.app.database;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 数据库连接池热调参的唯一运行时所有者。
 *
 * <p>受管池在装配期注册；池参数唯一真相源是 ConfigCenter 通用片段（{@link PoolTuning#FRAGMENT_ID}），
 * 构造期装载一次，之后订阅既有失效广播重载。热应用经 HikariCP 运行期 setter（运行中池即时生效，
 * 不断连接）。片段缺失 / 解析失败 / 池名未知时沿用当前生效值（fail-open），不拒启、不清空。
 *
 * <p>状态采集与调参决策同源：{@link #stats()} 汇总各池配置值 / 生效值 / 活跃 / 空闲 / 等待线程，
 * 以及数据库侧 {@code max_connections} 与 {@code pg_stat_activity} 连接分布（只读 SQL；非
 * PostgreSQL 后端时该段降级为 {@code unavailable}）。
 */
public class DatabasePoolManager {

    /** 日志器：记录热应用结果与降级告警。 */
    private static final Logger log = LoggerFactory.getLogger(DatabasePoolManager.class);

    /** 受管池注册表：池名 → 连接池实例（LinkedHashMap 保序，stats 输出稳定）。 */
    private final Map<String, HikariDataSource> pools;
    /** 配置中心：池参数片段的唯一读取方。 */
    private final ConfigCenter configCenter;
    /** 数据库侧统计的查询连接源（ConfigCenter 主池）。 */
    private final DataSource queryDataSource;

    /**
     * 构造并接管受管池：装载已存片段、订阅失效广播。事件总线缺失（裸上下文装配）时只做启动装载。
     */
    public DatabasePoolManager(Map<String, HikariDataSource> pools, ConfigCenter configCenter,
            DataSource queryDataSource, ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        this.pools = Map.copyOf(Objects.requireNonNull(pools, "pools"));
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.queryDataSource = Objects.requireNonNull(queryDataSource, "queryDataSource");
        CrossInstanceEventBus bus = eventBusProvider == null ? null : eventBusProvider.getIfAvailable();
        if (bus != null) {
            bus.subscribe(CrossInstanceEventType.AGENT_DEF_CHANGED, event -> applyStoredTuning());
        }
        applyStoredTuning();
    }

    /** 受管池名集合（不可变快照）。 */
    public List<String> managedPoolNames() {
        return List.copyOf(pools.keySet());
    }

    /**
     * 从 ConfigCenter 重读片段并热应用到受管池；片段缺失为 no-op，解析失败 WARN 跳过整个片段。
     */
    public void applyStoredTuning() {
        ConfigFragment fragment;
        try {
            fragment = configCenter.getFragment(PoolTuning.FRAGMENT_ID);
        } catch (RuntimeException absent) {
            return;
        }
        try {
            applyTuning(PoolTuning.fromFragment(fragment));
        } catch (RuntimeException malformed) {
            log.warn("[db-pool] 池参数片段内容非法，沿用当前生效值: {}", malformed.getMessage());
        }
    }

    /** 把池参数条目应用到受管池；未知池名跳过（WARN 一次由调用方判断，热应用静默跳过）。 */
    public void applyTuning(Map<String, PoolTuning> tunings) {
        for (PoolTuning tuning : tunings.values()) {
            HikariDataSource pool = pools.get(tuning.poolName());
            if (pool == null) {
                continue;
            }
            pool.setMaximumPoolSize(tuning.maximumPoolSize());
            pool.setMinimumIdle(tuning.minimumIdle());
            log.info("[db-pool] 池 {} 热应用: maximumPoolSize={} minimumIdle={}",
                    tuning.poolName(), tuning.maximumPoolSize(), tuning.minimumIdle());
        }
    }

    /** 池参数现状：片段配置值 + 运行时生效值。 */
    public Map<String, Object> poolConfig() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, HikariDataSource> entry : pools.entrySet()) {
            HikariDataSource pool = entry.getValue();
            PoolTuning configured = PoolTuning.storedTuningFor(configCenter, entry.getKey());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("poolName", entry.getKey());
            item.put("configuredMaximumPoolSize", configured == null ? null : configured.maximumPoolSize());
            item.put("configuredMinimumIdle", configured == null ? null : configured.minimumIdle());
            item.put("effectiveMaximumPoolSize", pool.getMaximumPoolSize());
            item.put("effectiveMinimumIdle", pool.getMinimumIdle());
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pools", items);
        return result;
    }

    /**
     * 运行态汇总：各池运行指标 + 数据库侧统计。数据库段非 PostgreSQL 时降级为 {@code "unavailable"}。
     */
    public Map<String, Object> stats() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, HikariDataSource> entry : pools.entrySet()) {
            HikariDataSource pool = entry.getValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("poolName", entry.getKey());
            item.put("maximumPoolSize", pool.getMaximumPoolSize());
            item.put("minimumIdle", pool.getMinimumIdle());
            HikariPoolMXBean mx = pool.isClosed() ? null : pool.getHikariPoolMXBean();
            if (mx != null) {
                item.put("activeConnections", mx.getActiveConnections());
                item.put("idleConnections", mx.getIdleConnections());
                item.put("totalConnections", mx.getTotalConnections());
                item.put("threadsAwaitingConnection", mx.getThreadsAwaitingConnection());
            } else {
                item.put("activeConnections", 0);
                item.put("idleConnections", 0);
                item.put("totalConnections", 0);
                item.put("threadsAwaitingConnection", 0);
            }
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pools", items);
        result.put("database", databaseStats());
        return result;
    }

    /** 数据库侧只读统计：max_connections 与 pg_stat_activity 连接分布；非 PostgreSQL 降级 unavailable。 */
    private Object databaseStats() {
        try (Connection connection = queryDataSource.getConnection();
             Statement statement = connection.createStatement()) {
            Map<String, Object> database = new LinkedHashMap<>();
            Integer maxConnections = scalarInt(statement,
                    "SELECT setting::int FROM pg_settings WHERE name = 'max_connections'");
            if (maxConnections != null) {
                database.put("maxConnections", maxConnections);
            }
            database.put("connectionsByState", groupCounts(statement,
                    "SELECT state, count(*)::int FROM pg_stat_activity WHERE datname IS NOT NULL"
                            + " GROUP BY state ORDER BY state"));
            database.put("connectionsByDatabase", groupCounts(statement,
                    "SELECT datname, count(*)::int FROM pg_stat_activity WHERE datname IS NOT NULL"
                            + " GROUP BY datname ORDER BY datname"));
            return database;
        } catch (SQLException | RuntimeException unsupported) {
            log.debug("[db-pool] 数据库侧统计不可用（非 PostgreSQL 或连接失败），降级: {}",
                    unsupported.getMessage());
            return "unavailable";
        }
    }

    /** 单值查询：无行返回 null。 */
    private static Integer scalarInt(Statement statement, String sql) throws SQLException {
        try (ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : null;
        }
    }

    /** 两列分组计数查询：第一列为键、第二列为计数，保序返回。 */
    private static Map<String, Integer> groupCounts(Statement statement, String sql) throws SQLException {
        Map<String, Integer> counts = new LinkedHashMap<>();
        try (ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                counts.put(rs.getString(1), rs.getInt(2));
            }
        }
        return counts;
    }
}
