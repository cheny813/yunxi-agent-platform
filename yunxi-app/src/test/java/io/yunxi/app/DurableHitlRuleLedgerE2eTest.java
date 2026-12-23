package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.Interaction;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTurn;
import io.agentscope.harness.agent.HarnessAgent;
import io.yunxi.app.admin.DurableAdminController;
import io.yunxi.app.admin.PermissionRuleAdminController;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentSpec;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import io.yunxi.runtime.AgentLookup;
import io.yunxi.runtime.permission.PermissionTemplateResolver;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Mono;

/**
 * 长期规则账本端到端：真实 LocalBackend 运行时 + 真实 InMemoryConfigCenter + 真实管理端点。
 * HITL 挂起 → 管理面 respond+saveRule 沉淀 ALLOW 规则 → 同类调用在新 Turn（重建后的权限上下文）
 * 直接放行不再 WAITING；DENY 沉淀后同类调用以框架拒绝语义收尾、工具从未执行；
 * 复核面撤销规则后 HITL 恢复。重建按生产同形状：每次 claim 经解析器读取账本合并权限上下文。
 */
class DurableHitlRuleLedgerE2eTest {

    @TempDir
    Path tempDir;

    @Test
    void respondSaveRuleSuppressesHitlAfterRebuildAndRevokeRestoresIt() throws Exception {
        Path store = tempDir.resolve("ledger");
        AtomicInteger calls = new AtomicInteger();
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        RecordingMetrics metrics = new RecordingMetrics();
        AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();
        Toolkit toolkit = jobToolkit(calls);

        // 生产同形状的重建工厂：每次 claim 按账本当前状态合并权限上下文（构建期合并）。
        AgentSpec.PermissionConfig permission = new AgentSpec.PermissionConfig(
                new AgentSpec.PermissionConfig.ToolGate(true, List.of("job")), null, null, null);
        PermissionTemplateResolver resolver = new PermissionTemplateResolver();
        try (DurableRuntime runtime = DurableTestAgents.runtime(store,
                DurableTestAgents.adapter(binding -> {
                    AgentPermissionRuleset ruleset =
                            configCenter.getPermissionRuleset("agent-1").orElse(null);
                    PermissionContextState context =
                            resolver.resolve(permission, List.<String>of(), ruleset);
                    return HarnessAgent.builder().fromAgent(ReActAgent.builder()
                            .name("scripted")
                            .model(new DurableTestAgents.ScriptedModel(true))
                            .toolkit(toolkit)
                            .permissionContext(context)
                            .build());
                }))) {
            HarnessAgent provisioned = mock(HarnessAgent.class);
            when(provisioned.getToolkit()).thenReturn(toolkit);
            AgentLookup lookup = mock(AgentLookup.class);
            when(lookup.get("agent-1")).thenReturn(provisioned);
            AgentCapabilityChangeNotifier capabilityNotifier = mock(AgentCapabilityChangeNotifier.class);
            MockMvc mvc = MockMvcBuilders.standaloneSetup(
                            new DurableAdminController(staticProvider(runtime),
                                    staticProvider(metrics), staticProvider(new RecordingSink(audit)),
                                    configCenter, lookup, capabilityNotifier),
                            new PermissionRuleAdminController(configCenter, capabilityNotifier,
                                    staticProvider(new RecordingSink(audit)), staticProvider(metrics)))
                    .setMessageConverters(new MappingJackson2HttpMessageConverter())
                    .build();
            runtime.start();

            // 第一轮：HITL 挂起，工具未执行。
            SessionKey first = new SessionKey("tenant-a", "chat-ledger-1");
            DurableTurn turn = runtime.createSession(first, "agent-1").submit("initial", "run job");
            awaitStatus(turn, TurnStatus.WAITING);
            assertThat(calls.get()).isZero();
            String interactionId = pendingConfirmationId(runtime,
                    new ThreadKey(first, "main"), turn.turnId());

            // 管理面裁决 + 沉淀：真实端点写入真实 ConfigCenter，落规则变更审计并触发热重建。
            mvc.perform(post("/v1/admin/durable/chat-ledger-1/threads/main/turns/"
                            + turn.turnId() + "/interactions/" + interactionId + "/respond")
                            .param("tenantId", "tenant-a")
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"requestId\":\"resp-1\",\"approved\":true,\"saveRule\":true}"))
                    .andExpect(status().isOk());
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(configCenter.getPermissionRuleset("agent-1")).isPresent();
            assertThat(audit.get().action()).isEqualTo("permission.rule.change");
            assertThat(audit.get().outcome()).isEqualTo("SUCCESS");
            verifyReprovisioned(capabilityNotifier);

            // 第二轮（新会话 → 权限上下文按账本重建）：同类调用直接放行，不再 WAITING。
            SessionKey second = new SessionKey("tenant-a", "chat-ledger-2");
            DurableTurn allowed = runtime.createSession(second, "agent-1").submit("initial", "run job");
            awaitStatus(allowed, TurnStatus.SUCCEEDED);
            assertThat(allowed.status().waiting()).isNull();
            assertThat(calls.get()).isEqualTo(2);

            // 复核面撤销：等价规则移除、规则集清空后摘除 ConfigCenter 条目。
            mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                            .param("tenantId", "tenant-a")
                            .param("toolName", "job")
                            .param("behavior", "ALLOW"))
                    .andExpect(status().isOk());
            assertThat(configCenter.getPermissionRuleset("agent-1")).isEmpty();

            // 第三轮（撤销后重建）：HITL 恢复。
            SessionKey third = new SessionKey("tenant-a", "chat-ledger-3");
            DurableTurn gated = runtime.createSession(third, "agent-1").submit("initial", "run job");
            awaitStatus(gated, TurnStatus.WAITING);
            assertThat(calls.get()).isEqualTo(2);
        }
    }

    @Test
    void respondSaveRuleDenyKeepsToolUnexecutedAfterRebuild() throws Exception {
        Path store = tempDir.resolve("ledger-deny");
        AtomicInteger calls = new AtomicInteger();
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        RecordingMetrics metrics = new RecordingMetrics();
        AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();
        Toolkit toolkit = jobToolkit(calls);
        AgentSpec.PermissionConfig permission = new AgentSpec.PermissionConfig(
                new AgentSpec.PermissionConfig.ToolGate(true, List.of("job")), null, null, null);
        PermissionTemplateResolver resolver = new PermissionTemplateResolver();
        try (DurableRuntime runtime = DurableTestAgents.runtime(store,
                DurableTestAgents.adapter(binding -> {
                    PermissionContextState context = resolver.resolve(permission, List.<String>of(),
                            configCenter.getPermissionRuleset("agent-1").orElse(null));
                    return HarnessAgent.builder().fromAgent(ReActAgent.builder()
                            .name("scripted")
                            .model(new DurableTestAgents.ScriptedModel(true))
                            .toolkit(toolkit)
                            .permissionContext(context)
                            .build());
                }))) {
            HarnessAgent provisioned = mock(HarnessAgent.class);
            when(provisioned.getToolkit()).thenReturn(toolkit);
            AgentLookup lookup = mock(AgentLookup.class);
            when(lookup.get("agent-1")).thenReturn(provisioned);
            MockMvc mvc = MockMvcBuilders.standaloneSetup(
                            new DurableAdminController(staticProvider(runtime),
                                    staticProvider(metrics), staticProvider(new RecordingSink(audit)),
                                    configCenter, lookup, mock(AgentCapabilityChangeNotifier.class)))
                    .setMessageConverters(new MappingJackson2HttpMessageConverter())
                    .build();
            runtime.start();

            SessionKey first = new SessionKey("tenant-a", "chat-ledger-deny-1");
            DurableTurn turn = runtime.createSession(first, "agent-1").submit("initial", "run job");
            awaitStatus(turn, TurnStatus.WAITING);
            String interactionId = pendingConfirmationId(runtime,
                    new ThreadKey(first, "main"), turn.turnId());

            mvc.perform(post("/v1/admin/durable/chat-ledger-deny-1/threads/main/turns/"
                            + turn.turnId() + "/interactions/" + interactionId + "/respond")
                            .param("tenantId", "tenant-a")
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"requestId\":\"deny-1\",\"approved\":false,\"saveRule\":true}"))
                    .andExpect(status().isOk());
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isZero();

            // 第二轮：账本 DENY 全模式生效——拒绝语义直接收尾，工具从未执行、不再挂起。
            SessionKey second = new SessionKey("tenant-a", "chat-ledger-deny-2");
            DurableTurn denied = runtime.createSession(second, "agent-1").submit("initial", "run job");
            awaitStatus(denied, TurnStatus.SUCCEEDED);
            assertThat(denied.status().waiting()).isNull();
            assertThat(calls.get()).isZero();
        }
    }

    /** 真实投影的 pending confirmation 交互 id：与待审工作台同口径。 */
    private static String pendingConfirmationId(
            DurableRuntime runtime, ThreadKey thread, String turnId) {
        List<Interaction> pending = runtime.backend().interactions(thread, turnId).stream()
                .filter(item -> "pending".equals(item.status()) && !item.automatic())
                .toList();
        assertThat(pending).hasSize(1);
        return pending.get(0).id();
    }

    /** 正常工具：真实注册，DEFAULT 权限下无放行规则时调用进入 HITL 确认。 */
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

    /** 布建器精确重建被真实端点触发（本测试经重建工厂按 claim 验证合并语义）。 */
    private static void verifyReprovisioned(AgentCapabilityChangeNotifier capabilityNotifier) {
        org.mockito.Mockito.verify(capabilityNotifier).notifyChanged("agent-1");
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

    private record RecordingSink(AtomicReference<AdminAuditEvent> audit) implements AdminAuditSink {
        @Override
        public void emit(AdminAuditEvent event) {
            audit.set(event);
        }

        @Override
        public List<AdminAuditEvent> query(io.yunxi.observability.AdminAuditQuery query) {
            return List.of();
        }
    }

    private static final class RecordingMetrics implements MetricRegistry {
        private final Map<String, Long> counters = new java.util.HashMap<>();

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
