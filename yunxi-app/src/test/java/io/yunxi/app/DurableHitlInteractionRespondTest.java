package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.ControlCommand;
import io.agentscope.durable.DurableTypes.ControlKind;
import io.agentscope.durable.DurableTypes.Interaction;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTurn;
import io.agentscope.durable.agentscope.AgentScopeAdapter;
import io.agentscope.harness.agent.HarnessAgent;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

/**
 * F-04/F-05 端到端：带 HITL ask 的工具调用使 Turn 持久停等（WAITING + confirmation 交互），
 * 管理面经框架 {@code SessionBackend.control}（kind=RESPOND，与管理端点同一提交通道）回写裁决后
 * Turn 恢复推进；重复裁决由框架拒绝；拒绝裁决以框架 DENIED 语义继续，平台不二次解释。
 */
class DurableHitlInteractionRespondTest {

    @TempDir
    Path tempDir;

    @Test
    void hitlConfirmationParksTurnUntilAdminRespondApproves() throws Exception {
        Path store = tempDir.resolve("hitl");
        SessionKey key = new SessionKey("tenant-a", "chat-hitl");
        ThreadKey thread = new ThreadKey(key, "main");
        AtomicInteger calls = new AtomicInteger();
        try (DurableRuntime runtime = DurableTestAgents.runtime(store,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        new DurableTestAgents.ScriptedModel(true), jobToolkit(calls), PermissionMode.DEFAULT)))) {
            runtime.start();
            DurableTurn turn = runtime.createSession(key, "agent-1")
                    .submit("initial", "run job");
            awaitStatus(turn, TurnStatus.WAITING);
            assertThat(calls.get()).isZero();

            // 管理面查询端点消费的同一 backend 投影：pending + confirmation + 非 automatic。
            List<Interaction> pending = runtime.backend().interactions(thread, turn.turnId())
                    .stream()
                    .filter(item -> "pending".equals(item.status()) && !item.automatic())
                    .toList();
            assertThat(pending).hasSize(1);
            assertThat(pending.get(0).kind()).isEqualTo("confirmation");
            assertThat(turn.status().waiting().key()).startsWith("interaction:");

            // 管理面 respond 端点的同一提交通道：SessionBackend.control（kind=RESPOND）。
            runtime.backend().control(thread, new ControlCommand(
                    turn.turnId(), "resp-1", ControlKind.RESPOND,
                    pending.get(0).id(), DurableJson.value(true), 0));
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isEqualTo(1);

            // 重复裁决（不同 requestId）由框架拒绝，不静默成功。
            assertThatThrownBy(() -> runtime.backend().control(thread, new ControlCommand(
                    turn.turnId(), "resp-2", ControlKind.RESPOND,
                    pending.get(0).id(), DurableJson.value(true), 0)))
                    .isInstanceOfSatisfying(io.agentscope.durable.DurableException.class,
                            e -> assertThat(e.code())
                                    .isEqualTo(io.agentscope.durable.DurableException.Code.CONFLICT));
        }
    }

    @Test
    void adminDenyResumesTurnWithFrameworkDeniedSemantics() throws Exception {
        Path store = tempDir.resolve("hitl-deny");
        SessionKey key = new SessionKey("tenant-a", "chat-hitl-deny");
        AtomicInteger calls = new AtomicInteger();
        DurableTestAgents.ScriptedModel model = new DurableTestAgents.ScriptedModel(true);
        try (DurableRuntime runtime = DurableTestAgents.runtime(store,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        model, jobToolkit(calls), PermissionMode.DEFAULT)))) {
            runtime.start();
            DurableTurn turn = runtime.createSession(key, "agent-1")
                    .submit("initial", "run job");
            awaitStatus(turn, TurnStatus.WAITING);
            String interactionId = runtime.backend()
                    .interactions(new ThreadKey(key, "main"), turn.turnId()).get(0).id();

            runtime.backend().control(new ThreadKey(key, "main"), new ControlCommand(
                    turn.turnId(), "deny-1", ControlKind.RESPOND,
                    interactionId, DurableJson.value(false), 0));
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isZero();

            // 拒绝语义由框架落地：模型第二轮输入携带 DENIED 工具结果，平台未改写。
            assertThat(model.inputs).hasSizeGreaterThanOrEqualTo(2);
            assertThat(model.inputs.get(model.inputs.size() - 1).stream()
                    .flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                    .anyMatch(r -> "call-1".equals(r.getId())
                            && r.getState() == ToolResultState.DENIED))
                    .isTrue();
        }
    }

    /** 正常工具：DEFAULT 权限下无放行规则，调用进入 HITL 确认。 */
    private static Toolkit jobToolkit(AtomicInteger calls) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerAgentTool(new ToolBase(
                ToolBase.builder()
                        .name("job")
                        .description("fixture")
                        .inputSchema(Map.of("type", "object"))) {
            @Override
            public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
                calls.incrementAndGet();
                return Mono.just(ToolResultBlock.text("job output")
                        .withIdAndName("call-1", "job")
                        .withState(ToolResultState.SUCCESS));
            }
        });
        return toolkit;
    }

    @Test
    void timeoutSweeperAutoDeniesInteractionPastSla() throws Exception {
        // 端到端：真实 LocalBackend + HITL 挂起 → 等待起点（框架 turn.waiting 事件）超 SLA →
        // 扫描器经框架 RESPOND 自动拒绝 → Turn 以框架 DENIED 语义收尾，工具从未执行。
        Path store = tempDir.resolve("hitl-timeout");
        SessionKey key = new SessionKey("tenant-a", "chat-hitl-timeout");
        ThreadKey thread = new ThreadKey(key, "main");
        AtomicInteger calls = new AtomicInteger();
        ConfigCenter configCenter = org.mockito.Mockito.mock(ConfigCenter.class);
        org.mockito.Mockito.when(configCenter.listTenants())
                .thenReturn(List.of(Tenant.active("tenant-a", "租户 A")));
        try (DurableRuntime runtime = DurableTestAgents.runtime(store,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        new DurableTestAgents.ScriptedModel(true), jobToolkit(calls), PermissionMode.DEFAULT)))) {
            runtime.start();
            DurableTurn turn = runtime.createSession(key, "agent-1")
                    .submit("initial", "run job");
            awaitStatus(turn, TurnStatus.WAITING);

            // SLA 1 秒：等待真实事件 occurredAt 老化过期（读的是真实事件日志，非测试桩）。
            Thread.sleep(1100);
            RecordingMetrics metrics = new RecordingMetrics();
            AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();
            new io.yunxi.app.admin.DurableInteractionTimeoutSweeper(
                    staticProvider(runtime), configCenter,
                    staticProvider(new AdminAuditSink() {
                        @Override
                        public void emit(AdminAuditEvent event) {
                            audit.set(event);
                        }

                        @Override
                        public List<AdminAuditEvent> query(
                                io.yunxi.observability.AdminAuditQuery query) {
                            return List.of();
                        }
                    }),
                    staticProvider(metrics), 1L)
                    .sweepForExpiredInteractions();

            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isZero();
            assertThat(metrics.counters.get("durable.interaction.timeout.accepted")).isEqualTo(1L);
            assertThat(audit.get().action()).isEqualTo("durable.interaction.timeout");
            assertThat(audit.get().outcome()).isEqualTo("SUCCESS");
            // 待审投影不再含该交互（已应答）。
            assertThat(runtime.backend().interactions(thread, turn.turnId()).stream()
                    .anyMatch(item -> "pending".equals(item.status()) && !item.automatic()))
                    .isFalse();
        }
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> staticProvider(T value) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    private static final class RecordingMetrics implements MetricRegistry {
        private final java.util.Map<String, Long> counters = new java.util.HashMap<>();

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
            return new MetricSnapshot(java.util.Map.copyOf(counters), java.util.Map.of(),
                    java.time.Instant.now());
        }
    }

    private static void awaitStatus(DurableTurn turn, TurnStatus expected)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (turn.status().status() == expected) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(turn.status().status()).isEqualTo(expected);
    }
}
