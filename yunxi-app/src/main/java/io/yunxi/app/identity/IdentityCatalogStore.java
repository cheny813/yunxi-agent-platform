package io.yunxi.app.identity;

import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.definition.OrgDirectory;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/**
 * 身份观测与机构目录存储：复用平台 DataSource 与表前缀白名单，SQL 全在 IdentityCatalogMapper.xml。
 *
 * <p>观测只回答"哪些身份调用过"，目录回答"机构是什么 / 在哪一层"；两者都不是计费真相源。
 */
public class IdentityCatalogStore {

    /** 表名前缀白名单：只允许字母/数字/下划线且首字符非数字。 */
    private static final Pattern SAFE_PREFIX = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private final SqlSessionFactory sqlSessionFactory;
    private final String observationTable;
    private final String orgDirectoryTable;

    /** 基于数据源与表前缀构造；前缀非法即 fail-fast。 */
    public IdentityCatalogStore(DataSource dataSource, String tablePrefix) {
        Objects.requireNonNull(dataSource, "dataSource");
        String prefix = tablePrefix == null || tablePrefix.isEmpty() ? "yunxi_" : tablePrefix;
        if (!SAFE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("非法表名前缀（只允许字母/数字/下划线）: " + prefix);
        }
        this.observationTable = prefix + "call_identity";
        this.orgDirectoryTable = prefix + "org_directory";
        Environment environment = new Environment("yunxi-identity", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(IdentityCatalogMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** upsert 一条观测身份。 */
    public void upsert(CallIdentityObservation row) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(IdentityCatalogMapper.class).upsertObservation(observationTable, row);
        }
    }

    /** 列出租户下全部观测行。 */
    public List<CallIdentityObservation> listObservations(String tenantId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(IdentityCatalogMapper.class).listObservations(observationTable, tenantId);
        }
    }

    /** 机构候选（去重 + 模糊 q）。 */
    public List<String> listOrgCandidates(String tenantId, String appId, String q) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(IdentityCatalogMapper.class)
                    .listOrgCandidates(observationTable, tenantId, appId, q);
        }
    }

    /** 用户候选（去重 + 可选 app/org + 模糊 q）。 */
    public List<String> listUserCandidates(String tenantId, String appId, String orgId, String q) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(IdentityCatalogMapper.class)
                    .listUserCandidates(observationTable, tenantId, appId, orgId, q);
        }
    }

    /** 写入目录条目：校验父机构同租户与无环后 upsert。 */
    public void writeOrg(OrgDirectory row) {
        validateParent(row.tenantId(), row.orgId(), row.parentOrgId());
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(IdentityCatalogMapper.class).upsertOrg(orgDirectoryTable, row);
        }
    }

    /** 列出租户下全部目录条目。 */
    public List<OrgDirectory> listOrgs(String tenantId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(IdentityCatalogMapper.class).listOrgs(orgDirectoryTable, tenantId);
        }
    }

    /** 读取单条目录条目。 */
    public Optional<OrgDirectory> getOrg(String tenantId, String orgId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return Optional.ofNullable(session.getMapper(IdentityCatalogMapper.class)
                    .getOrg(orgDirectoryTable, tenantId, orgId));
        }
    }

    /** 删除单条目录条目。 */
    public boolean deleteOrg(String tenantId, String orgId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(IdentityCatalogMapper.class).deleteOrg(orgDirectoryTable, tenantId, orgId) > 0;
        }
    }

    /**
     * 校验父链：parent 必须存在且同租户；沿 parent 上溯不可回到本机构（防环）。
     * 空 parent 表示顶层，直接放行。
     */
    private void validateParent(String tenantId, String orgId, String parentOrgId) {
        if (parentOrgId == null || parentOrgId.isEmpty()) {
            return;
        }
        if (parentOrgId.equals(orgId)) {
            throw new IllegalArgumentException("机构不可作为自己的父机构: " + orgId);
        }
        Set<String> visited = new HashSet<>();
        String cursor = parentOrgId;
        while (cursor != null && !cursor.isEmpty()) {
            if (!visited.add(cursor)) {
                throw new IllegalArgumentException("机构父链存在环: " + orgId);
            }
            if (cursor.equals(orgId)) {
                throw new IllegalArgumentException("机构父链成环: " + orgId + " -> " + parentOrgId);
            }
            final String current = cursor;
            OrgDirectory parent = getOrg(tenantId, current).orElseThrow(
                    () -> new IllegalArgumentException("父机构不存在或跨租户: " + current));
            cursor = parent.parentOrgId();
        }
    }
}
