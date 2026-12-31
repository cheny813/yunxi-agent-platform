package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceVersion;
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
 * 价目与账单存储：管理价目版本表与账单/账单行的读写，计费真相源均在 PostgreSQL。
 *
 * <p>与 {@link UsageLedgerStore} 同拓扑（复用平台 DataSource、同表前缀白名单、SQL 全在 BillingMapper.xml）。
 * 改价「关闭旧版本 + 插入新版本」与账单「头 + 行」均在同一显式本地事务内提交，崩溃整体回滚。
 */
public class BillingStore {

    /** 表名前缀白名单：只允许字母/数字/下划线且首字符非数字。 */
    private static final Pattern SAFE_PREFIX = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    /** MyBatis 会话工厂（复用外部注入连接池）。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** 价目表完整表名。 */
    private final String priceTable;
    /** 账单表完整表名。 */
    private final String billTable;
    /** 账单行表完整表名。 */
    private final String billLineTable;

    /** 基于数据源与表前缀构造存储；前缀非法即 fail-fast。 */
    public BillingStore(DataSource dataSource, String tablePrefix) {
        Objects.requireNonNull(dataSource, "dataSource");
        String prefix = tablePrefix == null || tablePrefix.isEmpty() ? "yunxi_" : tablePrefix;
        if (!SAFE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("非法计费表名前缀（只允许字母/数字/下划线）: " + prefix);
        }
        this.priceTable = prefix + "price_catalog";
        this.billTable = prefix + "bill";
        this.billLineTable = prefix + "bill_line";
        Environment environment = new Environment("yunxi-billing", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(BillingMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /**
     * 改价单事务：先关闭同键（租户 × 模型 × 指标）当前生效版本（valid_to = 新 valid_from），
     * 再插入新版本；任一步失败整体回滚。
     *
     * @return 是否成功关闭了旧版本（false 表示此前无生效版本，为首次定价）
     */
    public boolean writeVersion(PriceVersion newVersion) {
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            BillingMapper mapper = session.getMapper(BillingMapper.class);
            mapper.closeOpenPrice(priceTable, newVersion.tenantId(), newVersion.modelId(),
                    newVersion.priceMetric().name(), newVersion.validFrom(), newVersion.createdAt());
            mapper.insertPrice(priceTable, newVersion);
            session.commit();
            return true;
        } catch (RuntimeException e) {
            throw new IllegalStateException("写入价目版本失败: " + e.getMessage(), e);
        }
    }

    /** 列出某租户的全部价目版本；modelId/priceMetric 传 null 表示不过滤（modelId 空串过滤兜底价）。 */
    public List<PriceVersion> listPrices(String tenantId, String modelId, PriceMetric priceMetric) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(BillingMapper.class)
                    .listPrices(priceTable, tenantId, modelId,
                            priceMetric == null ? null : priceMetric.name());
        }
    }

    /**
     * 幂等写账单：账单头 + 明细行在同一事务内落库；同账期 + scope 已存在则不写明细、返回既有账单。
     *
     * @return 持久化的账单（含 id、createdAt、明细）
     */
    public Bill createBillIfAbsent(Bill computed, String createdAt) {
        Bill withTime = new Bill(0L, computed.tenantId(), computed.orgId(), computed.periodFrom(),
                computed.periodTo(), computed.currency(), computed.totalAmount(), computed.unpricedRows(),
                createdAt, computed.lines());
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            BillingMapper mapper = session.getMapper(BillingMapper.class);
            int inserted = mapper.insertBill(billTable, withTime);
            long billId;
            if (inserted == 0) {
                // 幂等命中：同账期 + scope 已存在，读既有头，不写明细。
                Bill existing = mapper.findBill(billTable, computed.tenantId(), computed.orgId(),
                        computed.periodFrom(), computed.periodTo());
                session.commit();
                return withLines(existing, mapper);
            }
            // insertBill 用 ON CONFLICT DO NOTHING，不回填自增 id；按唯一键读回生成 id。
            Bill persisted = mapper.findBill(billTable, computed.tenantId(), computed.orgId(),
                    computed.periodFrom(), computed.periodTo());
            billId = persisted.id();
            for (BillLine line : withTime.lines()) {
                mapper.insertBillLine(billLineTable, billId, line);
            }
            session.commit();
            return withLines(persisted, mapper);
        } catch (RuntimeException e) {
            throw new IllegalStateException("写入账单失败: " + e.getMessage(), e);
        }
    }

    /** 按账期 + scope 读既有账单（幂等命中）；不存在返回 null。 */
    public Bill findBill(String tenantId, String orgId, String from, String to) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return withLines(session.getMapper(BillingMapper.class)
                    .findBill(billTable, tenantId, orgId, from, to), session.getMapper(BillingMapper.class));
        }
    }

    /** 列出某租户全部账单（可按机构过滤）；不加载明细。 */
    public List<Bill> listBills(String tenantId, String orgId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(BillingMapper.class).listBills(billTable, tenantId, orgId);
        }
    }

    /** 按 id 读账单头 + 明细，供详情查询。 */
    public Bill findById(long billId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            BillingMapper mapper = session.getMapper(BillingMapper.class);
            // 先按 id 查头：listBills 无 id 过滤，直接用 findBill 需账期；此处走专用查询。
            Bill head = mapper.findBillById(billTable, billId);
            return head == null ? null : new Bill(head.id(), head.tenantId(), head.orgId(), head.periodFrom(),
                    head.periodTo(), head.currency(), head.totalAmount(), head.unpricedRows(), head.createdAt(),
                    mapper.listBillLines(billLineTable, billId));
        }
    }

    /** 给账单头附上明细行；头为 null 时原样返回 null。 */
    private Bill withLines(Bill head, BillingMapper mapper) {
        if (head == null) {
            return null;
        }
        return new Bill(head.id(), head.tenantId(), head.orgId(), head.periodFrom(), head.periodTo(),
                head.currency(), head.totalAmount(), head.unpricedRows(), head.createdAt(),
                mapper.listBillLines(billLineTable, head.id()));
    }
}
