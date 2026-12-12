package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.SessionSpec;
import io.agentscope.durable.DurableTypes.ThreadBinding;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.SessionBackend;
import io.agentscope.durable.codec.agentscope.AgentScopeCheckpointCodec;
import io.agentscope.extensions.durable.jdbc.LocalBackend;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 验证重启恢复、Durable 原生 lease/fencing 与租户 namespace 隔离（框架原生执行边界）。 */
class DurableRecoveryE2ETest {

    @TempDir
    Path tempDir;

    @Test
    void terminalTurnSurvivesRuntimeRestart() {
        Path store = tempDir.resolve("restart");
        SessionKey key = new SessionKey("default", "chat-restart");
        String turnId;
        try (DurableRuntime first = runtime(store)) {
            first.start();
            DurableCommandGateway gateway = new DurableCommandGateway(
                    first, TenantConfig.DISABLED, noopMetrics());
            gateway.execute(command(null, "chat-restart", "task-restart"),
                            new ProtocolEnvelope("web", "task-restart"))
                    .collectList().block(Duration.ofSeconds(30));
            turnId = first.backend().turns(new ThreadKey(key, "main"), null, 10)
                    .items().get(0).turnId();
        }
        assertThat(turnId).isNotNull();

        try (DurableRuntime second = runtime(store)) {
            second.start();
            assertThat(second.backend().turn(new ThreadKey(key, "main"), turnId).status())
                    .isEqualTo(TurnStatus.SUCCEEDED);
        }
    }

    @Test
    void nativeLeaseIsFencedBetweenTwoOwners() {
        Path store = tempDir.resolve("lease");
        try (SessionBackend backend = LocalBackend.open(store)) {
            SessionKey session = new SessionKey("default", "chat-lease");
            backend.create(new SessionSpec(session,
                    new ThreadBinding(DurableRuntimeConfiguration.HARNESS_NAME, "agent-1",
                            AgentScopeCheckpointCodec.STATE_VERSION),
                    DurableJson.value(null)));
            ThreadKey thread = new ThreadKey(session, "main");
            backend.submit(thread, "req-1", DurableJson.value(Map.of("text", "hello")));

            SessionBackend.ClaimOutcome first = backend.claimOutcome(thread, "owner-a", Duration.ofSeconds(30));
            assertThat(first.lease()).isNotNull();
            SessionBackend.ClaimOutcome second = backend.claimOutcome(thread, "owner-b", Duration.ofSeconds(30));
            assertThat(second.lease()).isNull();
            assertThat(second.status()).isNotEqualTo(SessionBackend.ClaimStatus.ACQUIRED);
        }
    }

    @Test
    void tenantsAreIsolatedBySessionNamespace() {
        Path store = tempDir.resolve("tenants");
        try (DurableRuntime runtime = runtime(store)) {
            runtime.start();
            DurableCommandGateway gateway = new DurableCommandGateway(
                    runtime, new TenantConfig(true, "default"), noopMetrics());
            gateway.execute(command("t-1", "same-chat", "task-1"), new ProtocolEnvelope("web", "task-1"))
                    .collectList().block(Duration.ofSeconds(30));
            gateway.execute(command("t-2", "same-chat", "task-2"), new ProtocolEnvelope("web", "task-2"))
                    .collectList().block(Duration.ofSeconds(30));

            SessionBackend backend = runtime.backend();
            assertThat(backend.session(new SessionKey("t-1", "same-chat"))).isNotNull();
            assertThat(backend.session(new SessionKey("t-2", "same-chat"))).isNotNull();
            assertThat(backend.turns(new ThreadKey(new SessionKey("t-1", "same-chat"), "main"), null, 10)
                    .items()).hasSize(1);
            assertThat(backend.turns(new ThreadKey(new SessionKey("t-2", "same-chat"), "main"), null, 10)
                    .items()).hasSize(1);
        }
    }

    private DurableRuntime runtime(Path directory) {
        return DurableTestAgents.runtime(directory,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        DurableTestAgents.fixed("ok"), new Toolkit())));
    }

    private static MetricRegistry noopMetrics() {
        return new MetricRegistry() {
            @Override
            public void incrementCounter(String name) {
                // 本测试不校验指标
            }

            @Override
            public void recordGauge(String name, double value) {
                // 本测试不校验 gauge
            }

            @Override
            public MetricSnapshot snapshot() {
                return new MetricSnapshot(new HashMap<>(), Map.of(), java.time.Instant.now());
            }
        };
    }

    private AgentCommand command(String tenantId, String sessionId, String taskId) {
        InvocationContext invocation = tenantId == null ? null : new InvocationContext(
                tenantId, TenantStatus.ACTIVE, "user-1", null, "trace-1", Map.of());
        return new AgentCommand("agent-1", "conversation-1", "user-1", sessionId,
                List.of(new io.agentscope.core.message.UserMessage("hello")), Map.of(), Map.of(),
                Map.of(), null, null, null, invocation, null, new ProtocolEnvelope("web", taskId));
    }
}
