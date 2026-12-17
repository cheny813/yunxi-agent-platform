package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceHit;
import io.yunxi.definition.TokenClass;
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
 * <p>唯一真相：金额 = input/1e6 × input价 + output/1e6 × output价（BigDecimal，6 位小数 HALF_UP）。
 * 无命中价目的类别按 0 计入但标记未计价行，不静默吞掉；分组键为 org/site/user/model，
 * 与账单行粒度一致——模型维度与价目键对齐，不同模型用量分行记账。
 * 价目命中经 {@link PriceResolver} 注入（精确模型命中 + 兜底回退在价目服务内完成），
 * 命中边界规则由 {@link io.yunxi.definition.TokenPrice#covers(String)} 定义。
 */
public final class BillingCalculator {

    /** 每百万 token 的换算基数。 */
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);
    /** 金额保留 6 位小数（与 DB NUMERIC(24,6) 一致）。 */
    private static final int MONEY_SCALE = 6;

    /** 价目解析器：按租户 + 模型 + token 类别 + 用量时刻返回命中价目，未命中返回 null。 */
    @FunctionalInterface
    public interface PriceResolver {
        PriceHit resolve(String tenantId, String modelId, TokenClass tokenClass, String occurredAt);
    }

    private BillingCalculator() {
    }

    /**
     * 按账期与 scope 从用量行构建账单：解析命中价目 → 逐行精确计算 → 按 org/site/user 汇总。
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
            PriceHit inHit = usage.inputTokens() > 0
                    ? resolver.resolve(tenantId, usage.modelId(), TokenClass.INPUT, usage.occurredAt()) : null;
            PriceHit outHit = usage.outputTokens() > 0
                    ? resolver.resolve(tenantId, usage.modelId(), TokenClass.OUTPUT, usage.occurredAt()) : null;

            boolean anyUnpriced = (usage.inputTokens() > 0 && inHit == null)
                    || (usage.outputTokens() > 0 && outHit == null);
            if (anyUnpriced) {
                unpricedRows++;
            }

            BigDecimal amount = BigDecimal.ZERO;
            Set<String> versions = new LinkedHashSet<>();
            if (inHit != null) {
                amount = amount.add(lineAmount(usage.inputTokens(), inHit.pricePerMillion()));
                versions.add(inHit.version());
            }
            if (outHit != null) {
                amount = amount.add(lineAmount(usage.outputTokens(), outHit.pricePerMillion()));
                versions.add(outHit.version());
            }

            GroupKey key = new GroupKey(usage.orgId(), usage.siteId(), usage.userId(), usage.modelId());
            Accumulator acc = groups.computeIfAbsent(key, k -> new Accumulator());
            acc.inputTokens += usage.inputTokens();
            acc.outputTokens += usage.outputTokens();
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
                    acc.inputTokens, acc.outputTokens, lineAmount, String.join(",", acc.versions)));
        }

        return new Bill(0L, tenantId, orgId, periodFrom, periodTo, "CNY",
                total.setScale(MONEY_SCALE, RoundingMode.HALF_UP), unpricedRows, "", lines);
    }

    /** 单个 token 类别的金额：tokens × 单价 / 1e6，6 位小数 HALF_UP。 */
    private static BigDecimal lineAmount(long tokens, BigDecimal pricePerMillion) {
        return BigDecimal.valueOf(tokens).multiply(pricePerMillion)
                .divide(MILLION, MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** 账单行分组键：org + site + user + model。 */
    private record GroupKey(String orgId, String siteId, String userId, String modelId) {
    }

    /** 分组累加器。 */
    private static final class Accumulator {
        long inputTokens;
        long outputTokens;
        BigDecimal amount = BigDecimal.ZERO;
        Set<String> versions = new LinkedHashSet<>();
    }
}
