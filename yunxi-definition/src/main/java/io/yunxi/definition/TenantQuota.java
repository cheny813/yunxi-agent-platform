package io.yunxi.definition;

/**
 * 租户配额定义（治理元数据）。按租户维度约束 Agent 调用：每日请求数、并发会话数、存储软阈值、每日 token、每日金额。
 * 任一字段为 {@code null} 表示该维度不限额（fail-open）。
 *
 * <p>{@code storageBytesLimit} 为存储软告警阈值（v1 按写入次数近似计数，非精确字节），
 * 由 {@code RedisTenantStorageMeter} 在运行时读取派生；其余由 {@code TenantQuotaMiddleware} 派生。
 * 配额不进入 {@code Tenant} 定义单一真相源——{@code Tenant} 仅携带不含配额/分片运行时状态的治理元数据。
 *
 * <p>配额覆盖的唯一权威存储是 ConfigCenter（{@code TenantQuotaConfig}）；本 record 是解析后的
 * 生效值形状，供运行时闸门消费。
 */
public record TenantQuota(
        /** 每日请求数上限；null 表示该维度不限额。 */
        Long dailyRequestLimit,
        /** 并发会话数上限；null 表示该维度不限额。 */
        Long concurrentSessionLimit,
        /** 存储软告警阈值（按写入次数近似）；null 表示不限额。 */
        Long storageBytesLimit,
        /** 每日 token 上限（input+output 累计）；null 表示不限额。 */
        Long dailyTokenLimit,
        /** 每日金额上限（单位微元，1e-6 元）；null 表示不限额。 */
        Long dailyCostLimit,
        /** 单次调用金额预留（微元）；null 表示运行时取内置默认预留。 */
        Long dailyCostReserve) {
}
