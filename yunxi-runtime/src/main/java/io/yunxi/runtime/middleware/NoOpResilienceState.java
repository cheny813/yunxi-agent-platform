package io.yunxi.runtime.middleware;

/**
 * 韧性状态的装配兜底实现（fail-open）：仅在未装配任何 {@link ResilienceState} bean 时由平台配置提供。
 *
 * <p>用途：独立 {@code AnnotationConfigApplicationContext}（如部分集成测试、嵌入式工具）只扫到
 * {@code RuntimeConfiguration} 而没有 app 模块的 {@code RedisResilienceState} bean 时，
 * 让中间件链仍能完成装配。完整生产上下文永远由 {@code RedisResilienceState} 提供真实共享状态，
 * 本实现不会被激活——它不是"standalone 运行模式"，只是装配健壮性兜底。
 *
 * <p>fail-open 语义：限流恒放行、熔断恒关闭、结果记录 no-op，绝不因治理组件缺失阻断业务。
 */
public class NoOpResilienceState implements ResilienceState {

    @Override
    public boolean acquirePermission(String key, int limit, int windowSeconds) {
        return true;
    }

    @Override
    public boolean isCircuitOpen(String key) {
        return false;
    }

    @Override
    public void recordOutcome(String key, boolean success, int failureRateThreshold, int minCalls, int openSeconds) {
        // 无状态可记，no-op。
    }
}
