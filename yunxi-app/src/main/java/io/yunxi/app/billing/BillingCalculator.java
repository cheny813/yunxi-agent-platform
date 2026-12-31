package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceHit;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.UsageRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 账单金额计算核心（纯函数，无 DB / 无副作用）：按账期用法用量行解析命中价目、精确计算金额并汇总。
 *
 * <p>唯一真相：金额 = Σ(指标用量 × 命中单价 / 指标单位量)，其中输入/输出 token 的指标单位量为 100 万，
 * 模型调用次数的单位量为 1000（每次模型调用结束事件记 1 次）；换算由 {@link PriceMetric} 统一承载，
 * 与实时配额计价同口径。无命中价目的指标按 0 计入但标记未计价行，不静默吞掉；
 * 分组键为 org/site/user/model，与账单行粒度一致。价目命中经 {@link PriceResolver} 注入
 * （精确模型命中 + 兜底回退在价目服务内完成）。
 */
public final class BillingCalculator {

    /** 金额保留 6 位小数（与 DB NUMERIC(24,6) 一致）。 */
    private static final int MONEY_SCALE = 6;

    /** 价目解析器：按租户 + 模型 + 指标 + 用量时刻返回命中价目，未命中返回 null。 */
    @FunctionalInterface
    public interface PriceResolver {
        PriceHit resolve(String tenantId, String modelId, PriceMetric priceMetric, String occurredAt);
    }

    private BillingCalculator() {
    }

    /**
     * 按账期与 scope 从用量行构建账单：解析命中价目 → 逐行精确计算 → 按 org/site/user/model 汇总。
     *
     * @param tenantId   归属租户
     * @param orgId      账单 scope（整租户账单传空串）
     * @param periodFrom 账期起（含，定宽 ISO-8601）
     * @param periodTo   账期止（不含，定宽 ISO-8601）
     * @param usages     账期内的用量行（已按 scope 过滤）
     * @param resolver   价目解析器
     * @return 不可变账单快照；createdAt 由持久化层回填，此处为空串
     */
    public static Bill build(String tenantId, String orgId, String periodFrom, String periodTo,
            List<UsageRecord> usages, PriceResolver resolver) {
        Map<GroupKey, Accumulator> groups = new LinkedHashMap<>();
        int unpricedRows = 0;

        for (UsageRecord usage : usages) {
            if (usage.chargeMode() != io.yunxi.definition.ChargeMode.CUSTOMER_BILLABLE) {
                continue;
            }
            PriceHit inHit = usage.inputTokens() > 0
                    ? resolver.resolve(tenantId, usage.modelId(), PriceMetric.INPUT_TOKENS, usage.occurredAt())
                    : null;
            PriceHit outHit = usage.outputTokens() > 0
                    ? resolver.resolve(tenantId, usage.modelId(), PriceMetric.OUTPUT_TOKENS, usage.occurredAt())
                    : null;
            PriceHit callHit = resolver.resolve(tenantId, usage.modelId(), PriceMetric.CALLS, usage.occurredAt());

            boolean anyUnpriced = (usage.inputTokens() > 0 && inHit == null)
                    || (usage.outputTokens() > 0 && outHit == null)
                    || callHit == null;
            if (anyUnpriced) {
                unpricedRows++;
            }

            BigDecimal amount = BigDecimal.ZERO;
            Set<String> versions = new LinkedHashSet<>();
            if (inHit != null) {
                amount = amount.add(inHit.priceMetric().amount(usage.inputTokens(), inHit.pricePerUnit()));
                versions.add(inHit.version());
            }
            if (outHit != null) {
                amount = amount.add(outHit.priceMetric().amount(usage.outputTokens(), outHit.pricePerUnit()));
                versions.add(outHit.version());
            }
            if (callHit != null) {
                amount = amount.add(callHit.priceMetric().amount(1L, callHit.pricePerUnit()));
                versions.add(callHit.version());
            }

            GroupKey key = new GroupKey(usage.orgId(), usage.siteId(), usage.userId(), usage.modelId());
            Accumulator acc = groups.computeIfAbsent(key, k -> new Accumulator());
            acc.inputTokens += usage.inputTokens();
            acc.outputTokens += usage.outputTokens();
            acc.callCount += 1L;
            acc.amount = acc.amount.add(amount);
            acc.versions.addAll(versions);
        }

        List<BillLine> lines = new ArrayList<>(groups.size());
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<GroupKey, Accumulator> entry : groups.entrySet()) {
            GroupKey key = entry.getKey();
            Accumulator acc = entry.getValue();
            BigDecimal lineAmount = acc.amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
            total = total.add(lineAmount);
            lines.add(new BillLine(0L, key.orgId(), key.siteId(), key.userId(), key.modelId(),
                    acc.inputTokens, acc.outputTokens, acc.callCount, lineAmount,
                    String.join(",", acc.versions)));
        }

        return new Bill(0L, tenantId, orgId, periodFrom, periodTo, "CNY",
                total.setScale(MONEY_SCALE, RoundingMode.HALF_UP), unpricedRows, "", lines);
    }

    /** 账单行分组键：org + site + user + model。 */
    private record GroupKey(String orgId, String siteId, String userId, String modelId) {
    }

    /** 分组累加器。 */
    private static final class Accumulator {
        long inputTokens;
        long outputTokens;
        long callCount;
        BigDecimal amount = BigDecimal.ZERO;
        Set<String> versions = new LinkedHashSet<>();
    }
}
