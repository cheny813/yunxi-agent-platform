package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import java.time.Instant;
import java.util.List;

/**
 * 账单服务：按账期 + scope 生成金额账单并支持幂等、查询与逐行对账。
 *
 * <p>金额计算委托 {@link BillingCalculator}（纯函数，唯一计算真相）；用量取账本、价目取价目服务，
 * 三者职责分离。账单是不可变快照：相同账期 + scope 重复生成返回既有账单，不产生重复行。
 */
public class BillService {

    /** 账本读取出口。 */
    private final UsageLedgerStore ledger;
    /** 价目解析出口。 */
    private final PriceService prices;
    /** 账单存储出口。 */
    private final BillingStore store;

    /** 注入账单、账本存储与价目服务构造服务。 */
    public BillService(BillingStore store, UsageLedgerStore ledger, PriceService prices) {
        this.store = store;
        this.ledger = ledger;
        this.prices = prices;
    }

    /**
     * 按账期 + scope 生成账单（幂等）：先在 DB 查既有账单，命中直接返回；否则解析用量与命中价目计算后落库。
     *
     * @param tenantId 归属租户
     * @param orgId    机构 scope（空串表示整租户）
     * @param from     账期起（含，定宽 ISO）
     * @param to       账期止（不含，定宽 ISO）
     * @return 不可变账单快照（含明细）
     */
    public Bill generate(String tenantId, String orgId, String from, String to) {
        if (tenantId == null || tenantId.isBlank() || from == null || from.isBlank()
                || to == null || to.isBlank() || from.compareTo(to) >= 0) {
            throw new IllegalArgumentException("账期参数非法（租户必填，账期起须早于止）");
        }
        String scopeOrg = orgId == null ? "" : orgId;

        Bill existing = store.findBill(tenantId, scopeOrg, from, to);
        if (existing != null) {
            return existing; // 幂等：同账期 + scope 已存在，直接返回既有快照。
        }

        List<io.yunxi.definition.UsageRecord> usages = ledger.query(
                UsageQueryFilter.forTenant(tenantId, scopeOrg, "", from, to)
                        .withChargeMode(io.yunxi.definition.ChargeMode.CUSTOMER_BILLABLE.name()));
        Bill computed = BillingCalculator.build(tenantId, scopeOrg, from, to, usages,
                (t, modelId, priceMetric, occurredAt) -> prices.resolve(t, modelId, priceMetric, occurredAt));
        return store.createBillIfAbsent(computed, UsageLedgerStore.fixedWidth(Instant.now()));
    }

    /** 列出某租户（可按机构过滤）的账单，不加载明细。 */
    public List<Bill> list(String tenantId, String orgId) {
        return store.listBills(tenantId, orgId == null ? "" : orgId);
    }

    /** 按 id 查账单详情（含逐行明细），供对账；不存在返回 null。 */
    public Bill detail(long billId) {
        return store.findById(billId);
    }
}
