package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceVersion;
import io.yunxi.definition.UsageRecord;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 客户账单生成只汇总 CUSTOMER_BILLABLE 用量，平台自耗行不计入客户账单。 */
class BillServiceChargeModeTest {

    @Test
    void generatePassesCustomerBillableFilterAndExcludesPlatformAbsorbed() {
        UsageLedgerStore ledger = mock(UsageLedgerStore.class);
        PriceService prices = mock(PriceService.class);
        BillingStore store = mock(BillingStore.class);
        when(store.findBill("t1", "", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z")).thenReturn(null);
        when(store.createBillIfAbsent(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));

        List<UsageRecord> all = List.of(
                new UsageRecord("t1", "", "orgA", "", "s", "u1", "m-a", "", 1_000_000, 1_000_000,
                        "2026-06-10T00:00:00Z", "t1", "r1",
                        ActorType.END_USER, AiScenes.AGENT_CHAT, CostBearerType.TENANT, "t1",
                        ChargeMode.CUSTOMER_BILLABLE),
                new UsageRecord("t1", "", "orgA", "", "s", "admin", "m-a", "", 5_000_000, 5_000_000,
                        "2026-06-10T00:00:00Z", "t2", "r2",
                        ActorType.STAFF, AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "platform",
                        ChargeMode.PLATFORM_ABSORBED));
        when(ledger.query(any(UsageQueryFilter.class))).thenAnswer(inv -> {
            UsageQueryFilter f = inv.getArgument(0);
            return all.stream().filter(r -> f.chargeMode().isEmpty()
                    || r.chargeMode().name().equals(f.chargeMode())).toList();
        });
        PriceVersion price = new PriceVersion("t1", "m-a", PriceMetric.INPUT_TOKENS,
                new BigDecimal("10"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        PriceVersion outPrice = new PriceVersion("t1", "m-a", PriceMetric.OUTPUT_TOKENS,
                new BigDecimal("10"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        when(prices.resolve(anyString(), anyString(), any(), anyString())).thenAnswer(inv -> {
            PriceMetric metric = inv.getArgument(2);
            if (metric == PriceMetric.CALLS) {
                return null;
            }
            PriceVersion p = metric == PriceMetric.INPUT_TOKENS ? price : outPrice;
            return new io.yunxi.definition.PriceHit(p.pricePerUnit(), p.priceMetric(), p.validFrom());
        });

        BillService service = new BillService(store, ledger, prices);
        var bill = service.generate("t1", "", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z");

        assertThat(bill.lines()).hasSize(1);
        assertThat(bill.lines().get(0).inputTokens()).isEqualTo(1_000_000L);
        assertThat(bill.totalAmount()).isEqualByComparingTo("20.00");

        // 纯函数层同样防御自耗行
        var pure = BillingCalculator.build("t1", "", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z", all,
                (t, m, metric, at) -> metric == PriceMetric.CALLS ? null : new io.yunxi.definition.PriceHit(
                        new BigDecimal("10"), metric, "v1"));
        assertThat(pure.lines()).hasSize(1);
        assertThat(pure.lines().get(0).inputTokens()).isEqualTo(1_000_000L);
    }
}
