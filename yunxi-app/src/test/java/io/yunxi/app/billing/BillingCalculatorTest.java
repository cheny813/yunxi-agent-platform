package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.definition.Bill;
import io.yunxi.definition.PriceHit;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceVersion;
import io.yunxi.definition.UsageRecord;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 账单金额计算与价目命中核心的单元测试（纯函数，无 DB）。
 *
 * <p>锁定五个口径：① 金额 = Σ(指标用量 × 命中单价 / 指标单位量)，BigDecimal 精确；
 * ② 价目按 [validFrom, validTo) 命中，边界含起不含止；③ 无命中价目的指标标记未计价行、不按 0 静默吞掉；
 * ④ 价目按「模型 × 指标」解析——精确模型命中优先，未命中回退租户默认兜底价；
 * ⑤ 账单行按 org/site/user/model 分组并记录调用次数，不同模型用量分行记账。
 */
class BillingCalculatorTest {

    /** 用固定价目表构造命中器：语义与 PriceService 一致；零价 CALLS 兜底用于隔离 token 指标测试。 */
    private static BillingCalculator.PriceResolver resolver(PriceVersion... prices) {
        Map<PriceMetric, List<PriceVersion>> byMetric = new java.util.EnumMap<>(PriceMetric.class);
        for (PriceVersion p : prices) {
            byMetric.computeIfAbsent(p.priceMetric(), k -> new java.util.ArrayList<>()).add(p);
        }
        return (tenant, modelId, priceMetric, instant) -> {
            List<PriceVersion> candidates = byMetric.getOrDefault(priceMetric, List.of());
            PriceVersion hit = candidates.stream()
                    .filter(p -> p.modelId().equals(modelId) && p.covers(instant))
                    .findFirst()
                    .orElse(null);
            if (hit == null && !modelId.isEmpty()) {
                hit = candidates.stream()
                        .filter(p -> p.modelId().isEmpty() && p.covers(instant))
                        .findFirst()
                        .orElse(null);
            }
            if (hit == null && priceMetric == PriceMetric.CALLS) {
                return new PriceHit(BigDecimal.ZERO, PriceMetric.CALLS, "free-calls");
            }
            return hit == null ? null
                    : new PriceHit(hit.pricePerUnit(), hit.priceMetric(), hit.modelId() + "@" + hit.validFrom());
        };
    }

    private static UsageRecord usage(String org, String user, String model, long in, long out, String at) {
        return new UsageRecord("t1", "", org, "", user, model, "", in, out, at, "trace-1", "reply-1");
    }

    @Test
    void amountUsesBigDecimalWithInputAndOutputAtPerMillionRate() {
        PriceVersion in = new PriceVersion("t1", "dashscope:qwen-plus", PriceMetric.INPUT_TOKENS,
                new BigDecimal("2.50"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        PriceVersion out = new PriceVersion("t1", "dashscope:qwen-plus", PriceMetric.OUTPUT_TOKENS,
                new BigDecimal("10"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        // 1_000_000 input * 2.50/1e6 = 2.50；500_000 output * 10/1e6 = 5.00
        UsageRecord row = usage("orgA", "u1", "dashscope:qwen-plus", 1_000_000L, 500_000L,
                "2026-06-01T10:00:00Z");

        Bill bill = BillingCalculator.build("t1", "orgA", "2026-06-01T00:00:00Z",
                "2026-07-01T00:00:00Z", List.of(row), resolver(in, out));

        assertThat(bill.totalAmount()).isEqualByComparingTo("7.50");
        assertThat(bill.lines()).singleElement().satisfies(line -> {
            assertThat(line.modelId()).isEqualTo("dashscope:qwen-plus");
            assertThat(line.inputTokens()).isEqualTo(1_000_000L);
            assertThat(line.outputTokens()).isEqualTo(500_000L);
            assertThat(line.callCount()).isEqualTo(1L);
            assertThat(line.amount()).isEqualByComparingTo("7.50");
        });
        assertThat(bill.unpricedRows()).isZero();
    }

    @Test
    void priceHitBoundaryIncludesValidFromExcludesValidTo() {
        PriceVersion oldIn = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("1"), "2026-01-01T00:00:00Z", "2026-06-01T00:00:00Z", "2026-01-01T00:00:00Z");
        PriceVersion newIn = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("3"), "2026-06-01T00:00:00Z", null, "2026-06-01T00:00:00Z");
        PriceVersion out = new PriceVersion("t1", "", PriceMetric.OUTPUT_TOKENS,
                new BigDecimal("0"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        BillingCalculator.PriceResolver r = resolver(oldIn, newIn, out);

        // validFrom 当刻命中新版本（含起点）；validTo 当刻命中新版本而非旧版本（不含终点）。
        PriceHit atBoundary = r.resolve("t1", "", PriceMetric.INPUT_TOKENS, "2026-06-01T00:00:00Z");
        PriceHit justBefore = r.resolve("t1", "", PriceMetric.INPUT_TOKENS, "2026-05-31T23:59:59Z");

        assertThat(atBoundary.pricePerUnit()).isEqualByComparingTo("3");
        assertThat(justBefore.pricePerUnit()).isEqualByComparingTo("1");
    }

    @Test
    void unpricedUsageIsMarkedNotSilentlyZero() {
        PriceVersion in = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("2"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        // 只配了 INPUT 兜底价，OUTPUT 未配 → 该行 output 未计价。
        UsageRecord row = usage("orgA", "u1", "dashscope:qwen-plus", 100L, 900L, "2026-06-01T10:00:00Z");

        Bill bill = BillingCalculator.build("t1", "orgA", "2026-06-01T00:00:00Z",
                "2026-07-01T00:00:00Z", List.of(row), resolver(in));

        assertThat(bill.unpricedRows()).isEqualTo(1);
        assertThat(bill.totalAmount()).isEqualByComparingTo("0.0002");
        assertThat(bill.lines()).singleElement().satisfies(line ->
                assertThat(line.priceVersion()).doesNotContain("OUTPUT"));
    }

    @Test
    void groupsLinesByOrgSiteUserAndModel() {
        PriceVersion in = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("1"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        PriceVersion out = new PriceVersion("t1", "", PriceMetric.OUTPUT_TOKENS,
                new BigDecimal("1"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        List<UsageRecord> rows = List.of(
                new UsageRecord("t1", "", "orgA", "site1", "u1", "m-a", "", 100, 0, "2026-06-01T10:00:00Z", "", ""),
                new UsageRecord("t1", "", "orgA", "site1", "u1", "m-c", "", 200, 0, "2026-06-01T11:00:00Z", "", ""),
                new UsageRecord("t1", "", "orgA", "site1", "u1", "m-a", "", 50, 0, "2026-06-01T12:00:00Z", "", ""),
                new UsageRecord("t1", "", "orgA", "site2", "u2", "m-b", "", 300, 0, "2026-06-01T13:00:00Z", "", ""));

        Bill bill = BillingCalculator.build("t1", "orgA", "2026-06-01T00:00:00Z",
                "2026-07-01T00:00:00Z", rows, resolver(in, out));

        // 同一 org/site/user 下不同模型的用量分行；同模型多行合并为一行。
        assertThat(bill.lines()).hasSize(3);
        assertThat(bill.lines()).filteredOn(l -> l.modelId().equals("m-a"))
                .singleElement().satisfies(l -> {
                    assertThat(l.inputTokens()).isEqualTo(150);
                    assertThat(l.callCount()).isEqualTo(2L);
                });
        assertThat(bill.lines()).filteredOn(l -> l.modelId().equals("m-c"))
                .singleElement().satisfies(l -> assertThat(l.inputTokens()).isEqualTo(200));
        assertThat(bill.totalAmount()).isEqualByComparingTo("0.00065");
    }

    @Test
    void exactModelPriceWinsAndFallbackCoversUnlistedModel() {
        // 精确模型价 2.0；兜底价 5.0。m-a 命中精确价，m-b 回退兜底价。
        PriceVersion exactIn = new PriceVersion("t1", "m-a", PriceMetric.INPUT_TOKENS,
                new BigDecimal("2"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        PriceVersion defaultIn = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("5"), "2026-01-01T00:00:00Z", null, "2026-01-01T00:00:00Z");
        List<UsageRecord> rows = List.of(
                usage("orgA", "u1", "m-a", 1_000_000L, 0, "2026-06-01T10:00:00Z"),
                usage("orgA", "u1", "m-b", 1_000_000L, 0, "2026-06-01T10:00:00Z"));

        Bill bill = BillingCalculator.build("t1", "orgA", "2026-06-01T00:00:00Z",
                "2026-07-01T00:00:00Z", rows, resolver(exactIn, defaultIn));

        assertThat(bill.unpricedRows()).isZero();
        assertThat(bill.lines()).hasSize(2);
        assertThat(bill.lines()).filteredOn(l -> l.modelId().equals("m-a"))
                .singleElement().satisfies(l -> assertThat(l.amount()).isEqualByComparingTo("2"));
        assertThat(bill.lines()).filteredOn(l -> l.modelId().equals("m-b"))
                .singleElement().satisfies(l -> {
                    assertThat(l.amount()).isEqualByComparingTo("5");
                    assertThat(l.priceVersion()).contains("@");
                });
    }
}
