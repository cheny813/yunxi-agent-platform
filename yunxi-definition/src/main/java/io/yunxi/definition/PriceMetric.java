package io.yunxi.definition;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 可计费指标与计价单位：价目按「模型 × 指标」记单价，单价口径由指标的 {@link #unitSize()} 定义。
 *
 * <p>token 指标以每百万 token 计价，调用次数指标以每千次调用计价；金额换算集中在本枚举，
 * 账单计算与实时配额计价共用同一口径，避免两处公式漂移。
 */
public enum PriceMetric {
    /** 输入 token：单价为每 1,000,000 输入 token 的金额。 */
    INPUT_TOKENS(1_000_000L, "每百万输入 token"),
    /** 输出 token：单价为每 1,000,000 输出 token 的金额。 */
    OUTPUT_TOKENS(1_000_000L, "每百万输出 token"),
    /** 模型调用次数：单价为每 1,000 次模型调用的金额，一次 {@code ModelCallEndEvent} 记 1 次。 */
    CALLS(1_000L, "每千次调用");

    /** 金额保留 6 位小数（与 DB NUMERIC(24,6) 一致）。 */
    private static final int MONEY_SCALE = 6;
    /** 微元换算基数：1 元 = 1,000,000 微元。 */
    private static final long MICROS_PER_YUAN = 1_000_000L;

    /** 单价对应的计量单位数量（如 1,000,000 token / 1,000 次）。 */
    private final long unitSize;
    /** 单价单位的中文说明，供管理端展示。 */
    private final String unitLabel;

    PriceMetric(long unitSize, String unitLabel) {
        if (unitSize <= 0 || MICROS_PER_YUAN % unitSize != 0) {
            throw new IllegalArgumentException("unitSize must divide " + MICROS_PER_YUAN);
        }
        this.unitSize = unitSize;
        this.unitLabel = unitLabel;
    }

    /** 单价对应的计量单位数量。 */
    public long unitSize() {
        return unitSize;
    }

    /** 单价单位的中文说明。 */
    public String unitLabel() {
        return unitLabel;
    }

    /** 按本指标换算精确金额：units × pricePerUnit / unitSize，6 位小数 HALF_UP。 */
    public BigDecimal amount(long units, BigDecimal pricePerUnit) {
        return BigDecimal.valueOf(units).multiply(pricePerUnit)
                .divide(BigDecimal.valueOf(unitSize), MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 按本指标换算微元（1e-6 元）：与 {@link #amount(long, BigDecimal)} 同一 6 位小数 HALF_UP 金额口径，
     * 乘积存在不足 1 微元的尾数时按微元 HALF_UP 取整；结果超出 long 范围时抛出。
     */
    public long costMicros(long units, BigDecimal pricePerUnit) {
        return amount(units, pricePerUnit)
                .multiply(BigDecimal.valueOf(MICROS_PER_YUAN))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
