package io.yunxi.definition;

import java.math.BigDecimal;

/**
 * 价目版本行（价目真相源的一条记录，DB append-only）。
 *
 * <p>每条记录是某租户某模型某计费指标在 {@code [validFrom, validTo)} 区间内的单价；
 * 单价的单位量由 {@link PriceMetric#unitSize()} 定义（如每百万 token / 每千次调用）。
 * modelId 为模型目录逻辑名，空串表示租户默认兜底价——计价先按精确模型命中，
 * 未命中回退兜底价。改价不改旧行：关闭旧版本 validTo + 插入新版本；历史永久保留供对账。
 */
public record PriceVersion(
        /** 归属租户。 */
        String tenantId,
        /** 模型目录逻辑名；空串表示租户默认兜底价（任意模型未精确命中时回退）。 */
        String modelId,
        /** 计费指标，同时决定单价单位量。 */
        PriceMetric priceMetric,
        /** 按指标单位量计价的非负单价（BigDecimal 精确金额）。 */
        BigDecimal pricePerUnit,
        /** 生效起始（含，定宽 ISO-8601）。 */
        String validFrom,
        /** 生效结束（不含，定宽 ISO-8601）；null 表示当前版本。 */
        String validTo,
        /** 创建时刻（定宽 ISO-8601）。 */
        String createdAt) {

    /** 构造校验：租户/指标/单价/生效起点必填；单价须非负；modelId null 归一为空串。 */
    public PriceVersion {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (modelId == null) {
            modelId = "";
        }
        if (priceMetric == null) {
            throw new IllegalArgumentException("priceMetric must not be null");
        }
        if (pricePerUnit == null || pricePerUnit.signum() < 0) {
            throw new IllegalArgumentException("pricePerUnit must be non-negative");
        }
        if (validFrom == null || validFrom.isBlank()) {
            throw new IllegalArgumentException("validFrom must not be blank");
        }
    }

    /** 该版本在给定时刻（定宽 ISO）是否生效：validFrom <= t < validTo（validTo 空表示至今）。 */
    public boolean covers(String fixedWidthInstant) {
        if (fixedWidthInstant == null || fixedWidthInstant.compareTo(validFrom) < 0) {
            return false;
        }
        return validTo == null || fixedWidthInstant.compareTo(validTo) < 0;
    }
}
