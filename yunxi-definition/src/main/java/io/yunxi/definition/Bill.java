package io.yunxi.definition;

import java.math.BigDecimal;
import java.util.List;

/**
 * 金额账单（不可变快照头 + 逐行明细）。
 *
 * <p>按账期 {@code [periodFrom, periodTo)} 与 scope（tenant + 可选 org）唯一，
 * 生成后不再重算；行明细供逐行对账。重复生成走幂等键返回既有账单。
 */
public record Bill(
        /** 持久化 id（生成前为 0）。 */
        long id,
        /** 归属租户。 */
        String tenantId,
        /** 机构 scope（整租户账单为空串）。 */
        String orgId,
        /** 账期起（含，定宽 ISO-8601）。 */
        String periodFrom,
        /** 账期止（不含，定宽 ISO-8601）。 */
        String periodTo,
        /** 币种。 */
        String currency,
        /** 账期总金额（BigDecimal 精确金额）。 */
        BigDecimal totalAmount,
        /** 无命中价目的用量行数（放行 + 标记）。 */
        int unpricedRows,
        /** 生成时刻（定宽 ISO-8601）。 */
        String createdAt,
        /** 逐行明细（不可变）。 */
        List<BillLine> lines) {

    /** 构造校验：租户/账期/金额必填；scope 归一；明细列表不可变。 */
    public Bill {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (periodFrom == null || periodFrom.isBlank() || periodTo == null || periodTo.isBlank()) {
            throw new IllegalArgumentException("period must not be blank");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        if (totalAmount == null) {
            throw new IllegalArgumentException("totalAmount must not be null");
        }
        orgId = orgId == null ? "" : orgId;
        createdAt = createdAt == null ? "" : createdAt;
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** 持久化投影构造器：明细行单独查询，列表/幂等查询不加载 lines。 */
    public Bill(long id, String tenantId, String orgId, String periodFrom, String periodTo,
            String currency, BigDecimal totalAmount, int unpricedRows, String createdAt) {
        this(id, tenantId, orgId, periodFrom, periodTo, currency, totalAmount, unpricedRows, createdAt, List.of());
    }

    /** 幂等键：账期 + scope（与 DB 唯一约束 uq_bill_period 一致）。 */
    public String idempotencyKey() {
        return tenantId + ":" + orgId + ":" + periodFrom + ":" + periodTo;
    }
}
