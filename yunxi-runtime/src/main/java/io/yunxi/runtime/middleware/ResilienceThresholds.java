package io.yunxi.runtime.middleware;

/**
 * 韧性阈值（限流 + 熔断），外部化配置的载体：由 yunxi-app 的 ResilienceProperties 绑定后传入。
 *
 * <p>默认值 {@link #defaults()} 为窗口 10 / 失败率 50% / 限流 100 每秒 / OPEN 等待 30 秒，
 * 未配置时取这些默认值。
 */
public record ResilienceThresholds(
        /** 熔断判定使用的滑动窗口大小（调用次数）。 */
        int slidingWindowSize,
        /** 触发熔断的失败率阈值（百分比）。 */
        int failureRateThreshold,
        /** 限流窗口内允许的最大调用数。 */
        int limitForPeriod,
        /** 限流窗口刷新周期（秒）。 */
        int limitRefreshSeconds,
        /** 熔断 OPEN 状态持续秒数。 */
        int waitOpenSeconds) {

    /** 返回默认阈值：窗口 10 / 失败率 50% / 限流 100 每秒 / OPEN 等待 30 秒。 */
    public static ResilienceThresholds defaults() {
        return new ResilienceThresholds(10, 50, 100, 1, 30);
    }
}
