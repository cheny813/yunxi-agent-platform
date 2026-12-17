package io.yunxi.definition;

import java.util.Optional;

/**
 * 租户配额覆盖（管理端可写的治理配置，ConfigCenter 持久化）。
 *
 * <p>配额覆盖的唯一权威存储：Web 管理端经 {@code /v1/admin/quota/**} 写入，经 ConfigCenter
 * 落 PostgreSQL 并跨实例失效广播。所有限额字段均可为 {@code null}（未设置）；字段全空等价
 * 于「该租户不限额」，{@link #toQuota()} 据此归一，运行时闸门按 fail-open 跳过。
 *
 * <p>金额维度口径：{@code dailyCostLimit} / {@code dailyCostReserve} 均以微元（1e-6 元）为单位的
 * 整数——与价目定义（元/百万 token）天然对齐：单价 × token 数即微元数，纯整数换算无精度损失。
 * 金额配额是强限额：入口按 {@code dailyCostReserve} 预留单次调用预估金额（null 时运行时取内置
 * 默认），调用结束按实际金额结算修正；预留 ≥ 实际即零超支。
 *
 * <p>本 record 不与运行时消费的 {@link TenantQuota} 合并任何出厂默认——不存在第二覆盖来源。
 */
public record TenantQuotaConfig(
        /** 归属租户。 */
        String tenantId,
        /** 每日请求数上限；null 表示该维度不限额。 */
        Long dailyRequestLimit,
        /** 并发会话数上限；null 表示该维度不限额。 */
        Long concurrentSessionLimit,
        /** 存储软告警阈值（按写入次数近似）；null 表示不限额。 */
        Long storageBytesLimit,
        /** 每日 token 上限（input+output 累计）；null 表示不限额。 */
        Long dailyTokenLimit,
        /** 每日金额上限（微元）；null 表示不限额。 */
        Long dailyCostLimit,
        /** 单次调用金额预留（微元）；null 表示运行时取内置默认预留。 */
        Long dailyCostReserve) {

    /** 构造校验：tenantId 必填。 */
    public TenantQuotaConfig {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
    }

    /** ConfigCenter 条目键（与 CallerPolicy 同款 kind 内唯一键）。 */
    public String itemId() {
        return tenantId;
    }

    /** 归一为运行时生效配额；字段全空表示不限额，返回 empty（运行时 fail-open）。 */
    public Optional<TenantQuota> toQuota() {
        if (dailyRequestLimit == null && concurrentSessionLimit == null
                && storageBytesLimit == null && dailyTokenLimit == null
                && dailyCostLimit == null) {
            return Optional.empty();
        }
        return Optional.of(new TenantQuota(dailyRequestLimit, concurrentSessionLimit, storageBytesLimit,
                dailyTokenLimit, dailyCostLimit, dailyCostReserve));
    }
}
