package io.yunxi.runtime.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * 韧性阈值外部化验证：默认值必须等于历史硬编码行为（集群后端消费这些阈值，不再构造 Resilience4j 配置）。
 */
class ResilienceMiddlewareTest {

    @Test
    void thresholdsDefaultToHistoricalBehavior() {
        ResilienceThresholds t = ResilienceThresholds.defaults();
        assertEquals(10, t.slidingWindowSize());
        assertEquals(50, t.failureRateThreshold());
        assertEquals(100, t.limitForPeriod());
        assertEquals(1, t.limitRefreshSeconds());
        assertEquals(30, t.waitOpenSeconds());
    }
}
