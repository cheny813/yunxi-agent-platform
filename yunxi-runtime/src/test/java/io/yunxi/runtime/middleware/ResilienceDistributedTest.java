package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ModelCallInput;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群韧性行为验证：限流与熔断一律走单一共享状态后端（集群是唯一形态，无进程内兜底分支）。
 */
class ResilienceDistributedTest {

    @Test
    void clusterRateLimitRejectsWhenSharedBackendDenies() {
        RecordingState state = new RecordingState();
        state.permit = false;

        Flux<AgentEvent> result = middlewareWith(state)
                .onModelCall(agentStub(), null, modelInput(), next -> Flux.empty());

        assertFalse(state.lastAcquireKey.isEmpty(), "限流必须咨询共享后端");
        assertTrue(hasError(result, "resilience rejected"), "共享后端拒绝时应快速失败");
    }

    @Test
    void clusterCircuitOpenRejectsBeforeCallingNext() {
        RecordingState state = new RecordingState();
        state.circuitOpen = true;

        Flux<AgentEvent> result = middlewareWith(state)
                .onModelCall(agentStub(), null, modelInput(),
                        next -> Flux.error(new AssertionError("熔断 OPEN 时不应调用下游")));

        assertTrue(hasError(result, "circuit open"), "集群熔断 OPEN 时应快速失败");
    }

    @Test
    void outcomeRecordedToSharedBackend() {
        RecordingState state = new RecordingState();

        middlewareWith(state)
                .onModelCall(agentStub(), null, modelInput(), next -> Flux.empty())
                .blockLast();

        assertTrue(state.outcomeRecorded, "调用结果必须上报共享熔断状态机");
        assertTrue(state.lastOutcomeSuccess);
    }

    private static ResilienceMiddleware middlewareWith(ResilienceState state) {
        io.yunxi.observability.MetricRegistry metrics =
                (io.yunxi.observability.MetricRegistry) java.lang.reflect.Proxy.newProxyInstance(
                        io.yunxi.observability.MetricRegistry.class.getClassLoader(),
                        new Class<?>[]{io.yunxi.observability.MetricRegistry.class},
                        (proxy, method, args) -> null);
        return new ResilienceMiddleware(metrics, null, null,
                new ResilienceThresholdsHolder(ResilienceThresholds.defaults()), state);
    }

    /** Agent 桩：仅需 getName() 构造限流键。 */
    private static Agent agentStub() {
        return (Agent) java.lang.reflect.Proxy.newProxyInstance(
                Agent.class.getClassLoader(), new Class<?>[]{Agent.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "test-agent";
                    case "getAgentId" -> "test-agent-id";
                    default -> null;
                });
    }

    /** 模型桩：仅需 getModelName() 构造限流键。 */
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

    private static boolean hasError(Flux<AgentEvent> flux, String messagePart) {
        try {
            flux.blockLast();
            return false;
        } catch (RuntimeException e) {
            return e.getMessage() != null && e.getMessage().contains(messagePart);
        }
    }

    /** 共享状态桩：记录最近一次调用参数以断言行为。 */
    private static final class RecordingState implements ResilienceState {
        private boolean permit = true;
        private boolean circuitOpen = false;
        private boolean outcomeRecorded = false;
        private boolean lastOutcomeSuccess = false;
        private String lastAcquireKey = "";

        @Override
        public boolean acquirePermission(String key, int limit, int windowSeconds) {
            lastAcquireKey = key;
            return permit;
        }

        @Override
        public boolean isCircuitOpen(String key) {
            return circuitOpen;
        }

        @Override
        public void recordOutcome(String key, boolean success, int failureRateThreshold, int minCalls, int openSeconds) {
            outcomeRecorded = true;
            lastOutcomeSuccess = success;
        }
    }
}
