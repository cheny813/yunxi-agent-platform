package io.yunxi.definition;

import java.math.BigDecimal;

/**
 * 价目命中结果：某租户某 token 类别在某用量时刻解析到的单价版本。
 *
 * <p>由价目服务按 {@code valid_from <= t < valid_to} 解析；未命中返回 null，
 * 账单生成据此把用量行标记为未计价，不按 0 静默吞掉。
 */
public record PriceHit(
        /** 每百万 token 单价（BigDecimal 精确金额）。 */
        BigDecimal pricePerMillion,
        /** 命中的价目版本标识（供账单行追溯）。 */
        String version) {

    /** 构造校验：单价与版本标识必填，单价非负。 */
    public PriceHit {
        if (pricePerMillion == null || pricePerMillion.signum() < 0) {
            throw new IllegalArgumentException("pricePerMillion must be non-negative");
        }
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
    }
}
