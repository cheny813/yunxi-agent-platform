package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.UserMessage;
import io.agentscope.durable.DurableException;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.SessionView;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.yunxi.definition.TenantStatus;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 验证 gateway 的租户 namespace、requestId 幂等、taskId→turnId 与 cancel 映射、关键运行时指标。 */
class DurableCommandGatewayTest {

    @TempDir
    Path tempDir;

    private final RecordingMetrics metrics = new RecordingMetrics();

    @Test
    void tenantIdBecomesSessionNamespaceAndMissingTenantFallsBackToDefault() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("ns"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, new TenantConfig(true, "default"));

            List<AgentEvent> events = gateway.execute(command("tenant-a", "chat-1", "task-a"),
                            new ProtocolEnvelope("web", "task-a"))
                    .collectList().block(Duration.ofSeconds(30));

            assertThat(events).anyMatch(AgentResultEvent.class::isInstance);
            assertThat(runtime.backend().session(new SessionKey("tenant-a", "chat-1"))).isNotNull();
            assertThatThrownBy(() -> runtime.backend().session(new SessionKey("default", "chat-1")))
                    .isInstanceOf(DurableException.class);

            gateway.execute(command(null, "chat-2", "task-default"),
                            new ProtocolEnvelope("web", "task-default"))
                    .collectList().block(Duration.ofSeconds(30));
            assertThat(runtime.backend().session(new SessionKey("default", "chat-2"))).isNotNull();
        }
    }

    @Test
    void stableRequestIdIsIdempotentForDuplicateSubmit() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("idem"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);
            AgentCommand command = command(null, "chat-idem", "task-idem");
            ProtocolEnvelope envelope = new ProtocolEnvelope("web", "task-idem");

            gateway.execute(command, envelope).collectList().block(Duration.ofSeconds(30));
            gateway.execute(command, envelope).collectList().block(Duration.ofSeconds(30));

            assertThat(runtime.backend().turns(new ThreadKey(
                            new SessionKey("default", "chat-idem"), "main"), null, 10)
                    .items()).hasSize(1);
        }
    }

    @Test
    void envelopeRequestIdControlsDurableAdmissionInsteadOfMessageHash() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("request-id"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);
            AgentCommand command = command(null, "chat-request-id", "task-1");

            gateway.execute(command, new ProtocolEnvelope("web", "task-1", "req-a"))
                    .collectList().block(Duration.ofSeconds(30));
            gateway.execute(command, new ProtocolEnvelope("web", "task-2", "req-b"))
                    .collectList().block(Duration.ofSeconds(30));

            assertThat(runtime.backend().turns(new ThreadKey(
                            new SessionKey("default", "chat-request-id"), "main"), null, 10)
                    .items()).hasSize(2);
        }
    }

    /** 身份持久化载体是会话元数据：worker 执行与恢复都从同一元数据读回。 */
    @Test
    void invocationIsPersistedInSessionMetadata() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("identity"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, new TenantConfig(true, "default"));

            gateway.execute(command("t-1", "chat-identity", "task-identity"),
                            new ProtocolEnvelope("web", "task-identity", "req-identity"))
                    .collectList().block(Duration.ofSeconds(30));

            SessionView view = runtime.backend().session(new SessionKey("t-1", "chat-identity"));
            InvocationContext restored = DurableSessionIdentity.invocation(view.metadata());
            assertThat(restored).isNotNull();
            assertThat(restored.tenantId()).isEqualTo("t-1");
            assertThat(restored.userId()).isEqualTo("user-1");
            assertThat(restored.traceId()).isEqualTo("trace-1");
        }
    }

    /** Durable input 保持框架原生形态：content 即用户文本，无协议信封 JSON。 */
    @Test
    void durableInputIsNativeUserContentWithoutEnvelopeJson() {
        java.util.concurrent.atomic.AtomicReference<com.fasterxml.jackson.databind.JsonNode> input =
                new java.util.concurrent.atomic.AtomicReference<>();
        try (DurableRuntime runtime = DurableTestAgents.runtime(tempDir.resolve("native-input"),
                DurableTestAgents.adapter(binding -> {
                    input.set(binding.context()
                            .get(io.agentscope.durable.HarnessContext.class)
                            .initialFrame().input());
                    return scriptedBuilder();
                }))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);

            gateway.execute(command(null, "chat-native", "task-native"),
                            new ProtocolEnvelope("web", "task-native", "req-native"))
                    .collectList().block(Duration.ofSeconds(30));

            com.fasterxml.jackson.databind.JsonNode wire = input.get();
            assertThat(wire).isNotNull();
            assertThat(wire.path("schemaVersion").asText()).isEqualTo("1");
            assertThat(wire.path("content").get(0).path("text").asText()).isEqualTo("hello");
            assertThat(wire.path("content")).hasSize(1);
        }
    }

    @Test
    void cancelMapsTaskIdToTurnIdAndIsIdempotent() throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (DurableRuntime runtime = DurableTestAgents.runtime(tempDir.resolve("cancel"),
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        DurableTestAgents.blocking(entered, release), new io.agentscope.core.tool.Toolkit())))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);

            gateway.execute(command(null, "chat-cancel", "task-cancel"),
                            new ProtocolEnvelope("web", "task-cancel"))
                    .subscribe();
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(gateway.cancel("task-cancel").block(Duration.ofSeconds(5))).isTrue();
            release.countDown();
            assertThat(gateway.cancel("task-cancel").block(Duration.ofSeconds(5))).isFalse();
        }
    }

    @Test
    void completedTurnDoesNotRemainCancellable() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("done"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);

            gateway.execute(command(null, "chat-done", "task-done"),
                            new ProtocolEnvelope("web", "task-done", "req-done"))
                    .collectList().block(Duration.ofSeconds(30));

            assertThat(gateway.cancel("task-done").block(Duration.ofSeconds(5))).isFalse();
        }
    }

    /** R9 指标关联：提交、幂等冲突、终态事件按有界命名落入平台计数器。 */
    @Test
    void metricsRecordSubmissionIdempotentReplayConflictAndTerminal() {
        try (DurableRuntime runtime = runtime(tempDir.resolve("metrics"))) {
            runtime.start();
            DurableCommandGateway gateway = gateway(runtime, TenantConfig.DISABLED);
            AgentCommand command = command(null, "chat-metrics", "task-metrics");
            ProtocolEnvelope envelope = new ProtocolEnvelope("web", "task-metrics", "req-metrics");

            gateway.execute(command, envelope).collectList().block(Duration.ofSeconds(30));
            gateway.execute(command, envelope).collectList().block(Duration.ofSeconds(30));

            assertThat(metrics.counters.get("durable.turn.submitted")).isEqualTo(2L);
            assertThat(metrics.counters.get("durable.turn.succeeded")).isGreaterThanOrEqualTo(1L);

            // 同 requestId 不同内容：框架幂等契约拒绝（CONFLICT），指标单独计数。
            AgentCommand changed = new AgentCommand("agent-1", "conversation-1", "user-1",
                    "chat-metrics", List.of(new UserMessage("changed")), Map.of(), Map.of(),
                    Map.of(), null, null, null, null, null,
                    new ProtocolEnvelope("web", "task-metrics", "req-metrics"));
            assertThatThrownBy(() -> gateway.execute(changed, envelope)
                    .collectList().block(Duration.ofSeconds(30)))
                    .isInstanceOfSatisfying(DurableException.class,
                            e -> assertThat(e.code()).isEqualTo(DurableException.Code.CONFLICT));
            assertThat(metrics.counters.get("durable.turn.conflict")).isEqualTo(1L);
        }
    }

    private io.agentscope.harness.agent.HarnessAgent.Builder scriptedBuilder() {
        return DurableTestAgents.scripted(
                DurableTestAgents.fixed("ok"), new io.agentscope.core.tool.Toolkit())
                .apply(null);
    }

    private DurableRuntime runtime(Path directory) {
        return DurableTestAgents.runtime(directory,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        DurableTestAgents.fixed("ok"), new io.agentscope.core.tool.Toolkit())));
    }

    private DurableCommandGateway gateway(DurableRuntime runtime, TenantConfig tenantConfig) {
        return new DurableCommandGateway(runtime, tenantConfig, metrics);
    }

    private AgentCommand command(String tenantId, String sessionId, String taskId) {
        InvocationContext invocation = tenantId == null ? null : new InvocationContext(
                tenantId, TenantStatus.ACTIVE, "user-1", null, "trace-1", Map.of());
        return new AgentCommand("agent-1", "conversation-1", "user-1", sessionId,
                List.of(new UserMessage("hello")), Map.of(), Map.of(), Map.of(),
                null, null, null, invocation, null, new ProtocolEnvelope("web", taskId));
    }

    /** 记录型指标 fake：断言计数器名称与次数。 */
    private static final class RecordingMetrics implements MetricRegistry {
        private final Map<String, Long> counters = new HashMap<>();

        @Override
        public void incrementCounter(String name) {
            counters.merge(name, 1L, Long::sum);
        }

        @Override
        public void recordGauge(String name, double value) {
            // 测试不涉及 gauge
        }

        @Override
        public MetricSnapshot snapshot() {
            return new MetricSnapshot(Map.copyOf(counters), Map.of(), java.time.Instant.now());
        }
    }
}
