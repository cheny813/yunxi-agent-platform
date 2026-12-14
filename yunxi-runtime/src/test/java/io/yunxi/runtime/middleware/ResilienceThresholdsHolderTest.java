package io.yunxi.runtime.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ModelCallInput;
import io.yunxi.observability.MetricRegistry;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/** 韧性阈值持引用契约：阈值运行期可换，中间件每次调用读当前值（管理端热调整的作用层）。 */
class ResilienceThresholdsHolderTest {

    private static MetricRegistry noopMetrics() {
        return (MetricRegistry) Proxy.newProxyInstance(
                MetricRegistry.class.getClassLoader(),
                new Class<?>[]{MetricRegistry.class},
                (proxy, method, args) -> null);
    }

    /** 共享状态桩：记录最近一次限流参数与结果回写参数。 */
    private static final class CapturingState implements ResilienceState {
        private int lastLimit;
        private int lastWindowSeconds;
        private int lastFailureRateThreshold;
        private int lastOpenSeconds;

        @Override
        public boolean acquirePermission(String key, int limit, int windowSeconds) {
            this.lastLimit = limit;
            this.lastWindowSeconds = windowSeconds;
            return true;
        }

        @Override
        public boolean isCircuitOpen(String key) {
            return false;
        }

        @Override
        public void recordOutcome(String key, boolean success, int failureRateThreshold, int minCalls, int openSeconds) {
            this.lastFailureRateThreshold = failureRateThreshold;
            this.lastOpenSeconds = openSeconds;
        }
    }

    private static Agent agentStub() {
        return (Agent) Proxy.newProxyInstance(
                Agent.class.getClassLoader(),
                new Class<?>[]{Agent.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "holder-test-agent";
                    case "getAgentId" -> "holder-test-agent-id";
                    default -> null;
                });
    }

    private static ModelCallInput modelInput() {
        io.agentscope.core.model.Model stub = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    java.util.List<io.agentscope.core.message.Msg> messages,
                    java.util.List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.empty();
            }

            @Override
            public String getModelName() {
                return "stub-model";
            }
        };
        return new ModelCallInput(null, null, null, stub);
    }

    @Test
    void holderInitialValueAndMutable() {
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        assertEquals(100, holder.get().limitForPeriod());

        holder.set(new ResilienceThresholds(10, 50, 500, 2, 30));
        assertEquals(500, holder.get().limitForPeriod());
        assertEquals(2, holder.get().limitRefreshSeconds());
    }

    @Test
    void middlewareReadsHolderAtEachCall() {
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        CapturingState state = new CapturingState();
        ResilienceMiddleware middleware = new ResilienceMiddleware(
                noopMetrics(), null, null, holder, state);

        middleware.onModelCall(agentStub(), null, modelInput(), next -> Flux.empty()).blockLast();
        assertEquals(100, state.lastLimit);
        assertEquals(1, state.lastWindowSeconds);
        assertEquals(50, state.lastFailureRateThreshold);
        assertEquals(30, state.lastOpenSeconds);

        holder.set(new ResilienceThresholds(10, 50, 500, 2, 45));

        middleware.onModelCall(agentStub(), null, modelInput(), next -> Flux.empty()).blockLast();
        assertEquals(500, state.lastLimit);
        assertEquals(2, state.lastWindowSeconds);
        assertEquals(45, state.lastOpenSeconds);
    }
}
