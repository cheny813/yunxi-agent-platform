package io.yunxi.app.billing;

import io.yunxi.definition.UsageRecord;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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

/**
 * 用量账本存储：append-only 写入与按账期 + scope 查询，计费唯一真相源。
 *
 * <p>所有 SQL 在 {@code BillingMapper.xml}，本类只组织参数与表名；表由部署期 SQL 脚本创建。
 * 表名前缀由构造时白名单校验（防 SQL 注入）；复用平台 DataSource，不私建连接池。
 * 落库异常向上抛出，由调用方（中间件）决定 fail-observable 降级，不在此静默吞掉。
 */
public class UsageLedgerStore {

    /** 表名前缀白名单：只允许字母/数字/下划线且首字符非数字。 */
    private static final Pattern SAFE_PREFIX = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    /** 定宽 ISO-8601 格式（UTC，字典序 = 时间序）。 */
    private static final DateTimeFormatter FIXED = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    /** MyBatis 会话工厂（复用外部注入连接池）。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** 用量账本完整表名。 */
    private final String usageTable;

    /** 基于数据源与表名前缀构造存储；前缀非法即 fail-fast。 */
    public UsageLedgerStore(DataSource dataSource, String tablePrefix) {
        Objects.requireNonNull(dataSource, "dataSource");
        String prefix = tablePrefix == null || tablePrefix.isEmpty() ? "yunxi_" : tablePrefix;
        if (!SAFE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("非法计费表名前缀（只允许字母/数字/下划线）: " + prefix);
        }
        this.usageTable = prefix + "usage_ledger";
        Environment environment = new Environment("yunxi-billing", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(BillingMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 追加一条用量账本行；落库异常向上抛，由调用方降级。 */
    public void append(UsageRecord row) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(BillingMapper.class).appendUsage(usageTable, row);
        }
    }

    /** 按账期 + scope + 模型查询用量行；orgId/modelId 空串表示不过滤。 */
    public List<UsageRecord> query(String tenantId, String orgId, String modelId, String from, String to) {
        return query(tenantId, orgId, "", modelId, from, to);
    }

    /** 按账期 + org/region/model scope 查询用量行；空串表示不过滤。 */
    public List<UsageRecord> query(String tenantId, String orgId, String regionId, String modelId,
            String from, String to) {
        return query(UsageQueryFilter.forTenant(tenantId, orgId, regionId, from, to).withModelId(modelId));
    }

    /** 按完整过滤对象查询单个租户用量；tenantId 必填非空。 */
    public List<UsageRecord> query(UsageQueryFilter filter) {
        if (filter == null || filter.tenantId() == null || filter.tenantId().isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(BillingMapper.class).queryUsage(usageTable, filter);
        }
    }

    /** 成本汇总专用查询：filter.tenantId 为空时跨业务租户聚合，调用方负责权限裁决。 */
    public List<UsageRecord> queryForSummary(UsageQueryFilter filter) {
        UsageQueryFilter effective = filter == null
                ? UsageQueryFilter.forTenant(null, "", "", "", "") : filter;
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(BillingMapper.class).queryUsageForSummary(usageTable, effective);
        }
    }

    /** 诊断旁路只读证据：按强制 tenant_id + trace_id 返回模型与 token 投影；参数空白返回空列表。 */
    public List<LedgerTraceUsageProjection> findByTraceId(String tenantId, String traceId, int limit) {
        if (tenantId == null || tenantId.isBlank() || traceId == null || traceId.isBlank()) {
            return List.of();
        }
        int effectiveLimit = Math.min(Math.max(limit, 1), 100);
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(BillingMapper.class)
                    .findLedgerByTraceId(usageTable, tenantId.trim(), traceId.trim(), effectiveLimit);
        }
    }

    /** 供账单/价目服务复用同一会话工厂（同一 mapper、同一数据源拓扑）。 */
    SqlSessionFactory sqlSessionFactory() {
        return sqlSessionFactory;
    }

    /** 账本表名（供同库同拓扑的账单/价目服务拼接各自表名）。 */
    String tablePrefix() {
        return usageTable.substring(0, usageTable.length() - "usage_ledger".length());
    }

    /** Instant 转定宽 ISO-8601 字符串（字典序 = 时间序），供账期命中与落库。 */
    public static String fixedWidth(Instant instant) {
        return FIXED.format(instant == null ? Instant.now() : instant);
    }
}
