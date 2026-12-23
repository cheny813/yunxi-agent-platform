package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableException;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.CommandReceipt;
import io.agentscope.durable.DurableTypes.ControlCommand;
import io.agentscope.durable.DurableTypes.ControlKind;
import io.agentscope.durable.DurableTypes.EventPage;
import io.agentscope.durable.DurableTypes.Interaction;
import io.agentscope.durable.DurableTypes.Lifecycle;
import io.agentscope.durable.DurableTypes.PublicEvent;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.SessionPage;
import io.agentscope.durable.DurableTypes.SessionView;
import io.agentscope.durable.DurableTypes.Signal;
import io.agentscope.durable.DurableTypes.ThreadBinding;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.ThreadPage;
import io.agentscope.durable.DurableTypes.ThreadSpec;
import io.agentscope.durable.DurableTypes.ThreadView;
import io.agentscope.durable.DurableTypes.TurnPage;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTypes.TurnView;
import io.agentscope.durable.DurableTypes.WaitCondition;
import io.agentscope.durable.SessionBackend;
import io.agentscope.harness.agent.HarnessAgent;
import io.yunxi.app.admin.DurableAdminController;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentPermissionRule;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.PermissionRuleBehavior;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import io.yunxi.runtime.AgentLookup;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Durable 管理端点契约：tenantId 必填且作为 namespace（租户隔离）、框架异常到 HTTP 语义映射
 * （NOT_FOUND→404、INVALID→400、CONFLICT→409）、UNKNOWN 证据对账经框架原生
 * {@code NativeToolReconciliation.submit} 提交（唯一入口 SessionBackend.signal），
 * 对账事件落 admin 审计（关联键 payload）与平台计数器。认证 / RBAC 由 E2E 全量上下文覆盖。
 */
class DurableAdminControllerTest {

    private final DurableRuntime runtime = mock(DurableRuntime.class);
    private final SessionBackend backend = mock(SessionBackend.class);
    private final RecordingMetrics metrics = new RecordingMetrics();
    private final AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();
    private final AtomicReference<Signal> signal = new AtomicReference<>();
    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AgentLookup agentLookup = mock(AgentLookup.class);
    private final AgentCapabilityChangeNotifier capabilityNotifier = mock(AgentCapabilityChangeNotifier.class);
    private final HarnessAgent agent = mock(HarnessAgent.class);
    private final Toolkit toolkit = mock(Toolkit.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<DurableRuntime> runtimeProvider = providerOf(runtime);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<MetricRegistry> metricsProvider = providerOf(metrics);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<AdminAuditSink> auditProvider = providerOf(new AdminAuditSink() {
        @Override
        public void emit(AdminAuditEvent event) {
            audit.set(event);
        }

        @Override
        public List<AdminAuditEvent> query(io.yunxi.observability.AdminAuditQuery query) {
            return List.of();
        }
    });

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(runtime.backend()).thenReturn(backend);
        doAnswer(invocation -> {
            signal.set(invocation.getArgument(2));
            return null;
        }).when(backend).signal(any(ThreadKey.class), any(), any(Signal.class));
        when(backend.thread(any(ThreadKey.class))).thenAnswer(inv -> threadView(inv.getArgument(0)));
        when(agentLookup.get("agent-1")).thenReturn(agent);
        when(agent.getToolkit()).thenReturn(toolkit);
        when(toolkit.getToolNames()).thenReturn(Set.of("shell", "read_file"));
        mvc = MockMvcBuilders.standaloneSetup(new DurableAdminController(
                        runtimeProvider, metricsProvider, auditProvider,
                        configCenter, agentLookup, capabilityNotifier))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void sessionsQueryUsesTenantAsNamespaceAndRequiresTenantId() throws Exception {
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(List.of(), null));

        mvc.perform(get("/v1/admin/durable").param("tenantId", "tenant-a"))
                .andExpect(status().isOk());
        verify(backend).listSessions(eq("tenant-a"), any(), anyInt());

        mvc.perform(get("/v1/admin/durable").param("tenantId", " "))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownTurnMapsToNotFound() throws Exception {
        when(backend.turn(any(ThreadKey.class), eq("turn-1")))
                .thenThrow(new DurableException(DurableException.Code.NOT_FOUND, "no turn"));

        mvc.perform(get("/v1/admin/durable/chat-1/threads/main/turns/turn-1")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void reconciliationSubmitsSignalThroughBackendAndEmitsAudit() throws Exception {
        String body = """
                {"requestId":"rec-1","evidenceRef":"audit://verified",
                 "outcomes":[{"callId":"call-1","toolName":"job","state":"SUCCESS","text":"verified output"}]}
                """;

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1/reconciliation")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted());

        Signal submitted = signal.get();
        assertThat(submitted).isNotNull();
        assertThat(submitted.key()).isEqualTo(WaitCondition.NATIVE_TOOL_RECONCILIATION);
        assertThat(metrics.counters.get("durable.reconciliation.accepted")).isEqualTo(1L);
        AdminAuditEvent event = audit.get();
        assertThat(event.tenantId()).isEqualTo("tenant-a");
        assertThat(event.action()).isEqualTo("durable.reconciliation");
        assertThat(event.outcome()).isEqualTo("SUCCESS");
        assertThat(event.payload()).containsEntry("threadId", "main")
                .containsEntry("turnId", "turn-1")
                .containsEntry("requestId", "rec-1")
                .containsEntry("sessionId", "chat-1");
    }

    @Test
    void busyTurnMapsReconciliationToConflictAndAuditsFailure() throws Exception {
        doThrow(new DurableException(DurableException.Code.CONFLICT, "Turn is not accepting"))
                .when(backend).signal(any(ThreadKey.class), any(), any(Signal.class));
        String body = """
                {"requestId":"rec-2","evidenceRef":"audit://verified",
                 "outcomes":[{"callId":"call-1","toolName":"job","state":"SUCCESS","text":"verified output"}]}
                """;

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1/reconciliation")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());

        assertThat(metrics.counters.get("durable.reconciliation.rejected")).isEqualTo(1L);
        assertThat(audit.get().outcome()).isEqualTo("FAILURE");
    }

    @Test
    void invalidEvidenceStateMapsToBadRequest() throws Exception {
        String body = """
                {"requestId":"rec-3","evidenceRef":"audit://verified",
                 "outcomes":[{"callId":"call-1","toolName":"job","state":"NOT_A_STATE","text":"x"}]}
                """;

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1/reconciliation")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());

        assertThat(metrics.counters.get("durable.reconciliation.rejected")).isEqualTo(1L);
    }

    @Test
    void runtimeAbsentYieldsNotFound() throws Exception {
        MockMvc disabled = MockMvcBuilders.standaloneSetup(new DurableAdminController(
                        providerOf(null), metricsProvider, auditProvider,
                        configCenter, agentLookup, capabilityNotifier))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
        disabled.perform(get("/v1/admin/durable").param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void pendingInteractionsRequiresTenantId() throws Exception {
        mvc.perform(get("/v1/admin/durable/pending-interactions").param("tenantId", " "))
                .andExpect(status().isBadRequest());
        verify(backend, never()).listSessions(any(), any(), anyInt());
    }

    @Test
    void pendingInteractionsProjectsWaitingTurnsWithPendingInteractionsOnly() throws Exception {
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(
                        List.of(new SessionView(session, "main", Lifecycle.OPEN, null)), null));
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.threads(eq(session), any(), anyInt()))
                .thenReturn(new ThreadPage(List.of(threadView(thread)), null));
        TurnView waiting = turnView(thread, "turn-1", TurnStatus.WAITING,
                new WaitCondition("interaction:confirm-1", 0, List.of("i-1")));
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(
                        waiting,
                        turnView(thread, "turn-2", TurnStatus.RUNNING, null)), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false),
                interaction("i-2", "turn-1", "confirmation", "answered", false),
                interaction("i-3", "turn-1", "external_execution", "pending", true)));

        mvc.perform(get("/v1/admin/durable/pending-interactions").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].sessionId").value("chat-1"))
                .andExpect(jsonPath("$.items[0].threadId").value("main"))
                .andExpect(jsonPath("$.items[0].turnId").value("turn-1"))
                .andExpect(jsonPath("$.items[0].waitingKey").value("interaction:confirm-1"))
                .andExpect(jsonPath("$.items[0].interactions.length()").value(1))
                .andExpect(jsonPath("$.items[0].interactions[0].interactionId").value("i-1"))
                .andExpect(jsonPath("$.items[0].interactions[0].kind").value("confirmation"))
                .andExpect(jsonPath("$.items[0].interactions[0].status").value("pending"));
    }

    @Test
    void pendingInteractionsReturnsEmptyListWhenNothingWaiting() throws Exception {
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(List.of(), null));

        mvc.perform(get("/v1/admin/durable/pending-interactions").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void pendingInteractionsExposesWaitingSinceFromLatestTurnWaitingEvent() throws Exception {
        // SLA 时钟唯一来源 = 框架事件日志：该 Turn 最新 turn.waiting 事件的 occurredAt（事件 newest-first）。
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(
                        List.of(new SessionView(session, "main", Lifecycle.OPEN, null)), null));
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.threads(eq(session), any(), anyInt()))
                .thenReturn(new ThreadPage(List.of(threadView(thread)), null));
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(turnView(thread, "turn-1", TurnStatus.WAITING,
                        new WaitCondition("interaction:confirm-1", 0, List.of("i-1")))), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false)));
        when(backend.eventsBefore(eq(thread), isNull(), anyInt())).thenReturn(new EventPage(
                List.of(
                        new PublicEvent("1", "e-2", session, "main", "turn-1", null, null, "2",
                                "c-2", 1730000002000L, "turn.resumed", DurableJson.value(null)),
                        new PublicEvent("1", "e-1", session, "main", "turn-1", null, null, "1",
                                "c-1", 1730000001000L, "turn.waiting", DurableJson.value(null))),
                "c-0", "c-2", "0", "2"));

        mvc.perform(get("/v1/admin/durable/pending-interactions").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].waitingSince").value(1730000001000L));
    }

    @Test
    void pendingInteractionsOmitsWaitingSinceWhenEventLogHasNoWaitingMarker() throws Exception {
        // 事件日志读不到 turn.waiting（如保留期清理掉）时不猜测：waitingSince 为 null，超时扫描器对
        // 无时钟的候选不动作。
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(
                        List.of(new SessionView(session, "main", Lifecycle.OPEN, null)), null));
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.threads(eq(session), any(), anyInt()))
                .thenReturn(new ThreadPage(List.of(threadView(thread)), null));
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(turnView(thread, "turn-1", TurnStatus.WAITING,
                        new WaitCondition("interaction:confirm-1", 0, List.of("i-1")))), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false)));
        when(backend.eventsBefore(eq(thread), isNull(), anyInt())).thenReturn(new EventPage(
                List.of(), null, "", "0", "0"));

        mvc.perform(get("/v1/admin/durable/pending-interactions").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].waitingSince").doesNotExist());
    }

    @Test
    void pendingInteractionsWithSessionIdScopesToSingleSession() throws Exception {
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.threads(eq(session), any(), anyInt()))
                .thenReturn(new ThreadPage(List.of(threadView(thread)), null));
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(), null));

        mvc.perform(get("/v1/admin/durable/pending-interactions")
                        .param("tenantId", "tenant-a")
                        .param("sessionId", "chat-1"))
                .andExpect(status().isOk());
        verify(backend, never()).listSessions(any(), any(), anyInt());
    }

    @Test
    void respondSubmitsControlCommandAndEmitsAudit() throws Exception {
        AtomicReference<ThreadKey> threadRef = new AtomicReference<>();
        AtomicReference<ControlCommand> commandRef = new AtomicReference<>();
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenAnswer(invocation -> {
                    threadRef.set(invocation.getArgument(0));
                    commandRef.set(invocation.getArgument(1));
                    return mock(CommandReceipt.class);
                });

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-1\",\"approved\":true}"))
                .andExpect(status().isOk());

        assertThat(threadRef.get()).isEqualTo(new ThreadKey(new SessionKey("tenant-a", "chat-1"), "main"));
        ControlCommand submitted = commandRef.get();
        assertThat(submitted).isNotNull();
        assertThat(submitted.turnId()).isEqualTo("turn-1");
        assertThat(submitted.requestId()).isEqualTo("resp-1");
        assertThat(submitted.kind()).isEqualTo(ControlKind.RESPOND);
        assertThat(submitted.target()).isEqualTo("i-1");
        assertThat(submitted.value().isBoolean()).isTrue();
        assertThat(submitted.value().asBoolean()).isTrue();
        assertThat(metrics.counters.get("durable.interaction.respond.accepted")).isEqualTo(1L);
        AdminAuditEvent event = audit.get();
        assertThat(event.tenantId()).isEqualTo("tenant-a");
        assertThat(event.action()).isEqualTo("durable.interaction.respond");
        assertThat(event.outcome()).isEqualTo("SUCCESS");
        assertThat(event.payload()).containsEntry("threadId", "main")
                .containsEntry("turnId", "turn-1")
                .containsEntry("interactionId", "i-1")
                .containsEntry("requestId", "resp-1")
                .containsEntry("sessionId", "chat-1");
    }

    @Test
    void respondRequiresRequestIdAndApproval() throws Exception {
        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\" \",\"approved\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-1\"}"))
                .andExpect(status().isBadRequest());
        verify(backend, never()).control(any(), any());
    }

    @Test
    void respondRejectionsMapToHttpSemanticsAndAuditFailure() throws Exception {
        String body = "{\"requestId\":\"resp-1\",\"approved\":false}";
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenThrow(new DurableException(DurableException.Code.NOT_FOUND, "gone"));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());

        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenThrow(new DurableException(DurableException.Code.CONFLICT, "already responded"));
        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());

        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenThrow(new DurableException(DurableException.Code.INCOMPATIBLE, "unsupported kind"));
        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());

        assertThat(metrics.counters.get("durable.interaction.respond.rejected")).isEqualTo(3L);
        assertThat(audit.get().outcome()).isEqualTo("FAILURE");
    }

    @Test
    void respondWithoutRuntimeYieldsNotFound() throws Exception {
        MockMvc disabled = MockMvcBuilders.standaloneSetup(new DurableAdminController(
                        providerOf(null), metricsProvider, auditProvider,
                        configCenter, agentLookup, capabilityNotifier))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
        disabled.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-1\",\"approved\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void respondWithSaveRulePersistsRuleAndReprovisionsAgent() throws Exception {
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(mock(CommandReceipt.class));
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.empty());

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-1\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isOk());

        verify(backend).control(any(ThreadKey.class), any(ControlCommand.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentPermissionRuleset> captor = ArgumentCaptor.forClass(AgentPermissionRuleset.class);
        verify(configCenter).registerPermissionRuleset(captor.capture());
        AgentPermissionRuleset saved = captor.getValue();
        assertThat(saved.agentId()).isEqualTo("agent-1");
        assertThat(saved.rules()).hasSize(1);
        AgentPermissionRule rule = saved.rules().get(0);
        assertThat(rule.tenantId()).isEqualTo("tenant-a");
        assertThat(rule.toolName()).isEqualTo("shell");
        assertThat(rule.behavior()).isEqualTo(PermissionRuleBehavior.ALLOW);
        assertThat(rule.ruleContent()).isNull();
        assertThat(rule.createdBy()).isEqualTo("admin");
        verify(capabilityNotifier).notifyChanged("agent-1");
        assertThat(metrics.counters.get("durable.interaction.respond.accepted")).isEqualTo(1L);
        assertThat(audit.get().action()).isEqualTo("permission.rule.change");
        assertThat(audit.get().outcome()).isEqualTo("SUCCESS");
        assertThat(audit.get().payload()).containsEntry("agentId", "agent-1")
                .containsEntry("toolName", "shell")
                .containsEntry("behavior", "ALLOW");
    }

    @Test
    void respondWithSaveRuleDerivesDenyFromRejection() throws Exception {
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(mock(CommandReceipt.class));
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.empty());

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-2\",\"approved\":false,\"saveRule\":true}"))
                .andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentPermissionRuleset> captor = ArgumentCaptor.forClass(AgentPermissionRuleset.class);
        verify(configCenter).registerPermissionRuleset(captor.capture());
        assertThat(captor.getValue().rules().get(0).behavior()).isEqualTo(PermissionRuleBehavior.DENY);
    }

    @Test
    void respondWithSaveRuleUpsertReplacesEquivalentRule() throws Exception {
        // 同 (toolName, behavior) 的等价规则重复沉淀时整体替换，规则集不膨胀。
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(mock(CommandReceipt.class));
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(new AgentPermissionRule(
                        "tenant-a", "agent-1", "shell", PermissionRuleBehavior.ALLOW, null,
                        "2026-12-01T00:00:00Z", "admin")), "2026-12-01T00:00:00Z")));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-3\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentPermissionRuleset> captor = ArgumentCaptor.forClass(AgentPermissionRuleset.class);
        verify(configCenter).registerPermissionRuleset(captor.capture());
        assertThat(captor.getValue().rules()).hasSize(1);
    }

    @Test
    void respondWithSaveRuleRejectsUnknownToolBeforeRespond() throws Exception {
        // 未知工具在裁决提交前拒绝：不会产生一条永不匹配的死规则，也不产生半截裁决。
        when(toolkit.getToolNames()).thenReturn(Set.of("read_file"));
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-4\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isBadRequest());

        verify(backend, never()).control(any(), any());
        verify(configCenter, never()).registerPermissionRuleset(any());
        verify(capabilityNotifier, never()).notifyChanged(any());
    }

    @Test
    void respondWithSaveRuleRejectsWhenInteractionLacksToolEvidence() throws Exception {
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1")))));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-5\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isBadRequest());

        verify(backend, never()).control(any(), any());
        verify(configCenter, never()).registerPermissionRuleset(any());
    }

    @Test
    void respondWithSaveRuleDoesNotPersistWhenFrameworkRejectsRespond() throws Exception {
        // 记账以裁决成功为前提：框架拒绝 respond 时不得写规则、不得热重建。
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenThrow(new DurableException(DurableException.Code.CONFLICT, "already responded"));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-6\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isConflict());

        verify(configCenter, never()).registerPermissionRuleset(any());
        verify(capabilityNotifier, never()).notifyChanged(any());
        assertThat(audit.get().outcome()).isEqualTo("FAILURE");
        assertThat(metrics.counters.get("durable.interaction.respond.rejected")).isEqualTo(1L);
    }

    @Test
    void respondWithSaveRuleReplacesOppositeBehaviorRule() throws Exception {
        // 先拒后批：同工具既有 DENY 规则时批准沉淀须整条替换为 ALLOW——框架判定顺序 deny 最优先，
        // 异向共存会让"批准并记住"静默无效，且模板 ASK 已被账本 ALLOW 抑制而失去人工闸门。
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(mock(CommandReceipt.class));
        when(backend.interactions(any(ThreadKey.class), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1", "turn-1", "confirmation", "pending", false,
                        DurableJson.value(Map.of("id", "call-1", "name", "shell")))));
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(new AgentPermissionRule(
                        "tenant-a", "agent-1", "shell", PermissionRuleBehavior.DENY, null,
                        "2026-12-01T00:00:00Z", "admin")), "2026-12-01T00:00:00Z")));

        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-7\",\"approved\":true,\"saveRule\":true}"))
                .andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentPermissionRuleset> captor = ArgumentCaptor.forClass(AgentPermissionRuleset.class);
        verify(configCenter).registerPermissionRuleset(captor.capture());
        assertThat(captor.getValue().rules()).hasSize(1);
        assertThat(captor.getValue().rules().get(0).behavior()).isEqualTo(PermissionRuleBehavior.ALLOW);
    }

    @Test
    void concurrentSaveRulesPreserveEveryRule() throws Exception {
        // 并发裁决同一 Agent 的多个工具：读-改-写段按 agentId 串行化，任何一条规则不得静默丢失。
        List<String> tools = List.of("shell", "read_file", "write_file", "search");
        when(toolkit.getToolNames()).thenReturn(Set.copyOf(tools));
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(mock(CommandReceipt.class));
        when(backend.interactions(any(ThreadKey.class), any())).thenReturn(
                java.util.stream.IntStream.range(0, tools.size())
                        .mapToObj(i -> interaction("i-" + i, "turn-1", "confirmation", "pending", false,
                                DurableJson.value(Map.of("id", "call-" + i, "name", tools.get(i)))))
                        .toList());
        AtomicReference<AgentPermissionRuleset> latest = new AtomicReference<>();
        when(configCenter.getPermissionRuleset("agent-1")).thenAnswer(inv -> Optional.ofNullable(latest.get()));
        doAnswer(invocation -> {
            latest.set(invocation.getArgument(0));
            return null;
        }).when(configCenter).registerPermissionRuleset(any());

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < tools.size(); i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    try {
                        mvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                                        + "/interactions/i-" + index + "/respond")
                                        .param("tenantId", "tenant-a")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"requestId\":\"resp-c" + index
                                                + "\",\"approved\":true,\"saveRule\":true}"))
                                .andExpect(status().isOk());
                    } catch (Exception error) {
                        throw new IllegalStateException(error);
                    }
                }));
            }
            for (java.util.concurrent.Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(latest.get()).isNotNull();
        assertThat(latest.get().rules())
                .extracting(AgentPermissionRule::toolName)
                .containsExactlyInAnyOrderElementsOf(tools);
    }

    private static ThreadView threadView(ThreadKey key) {
        return new ThreadView(
                new ThreadSpec(key, new ThreadBinding("yunxi-durable-harness", "agent-1", "v1")),
                Lifecycle.OPEN);
    }

    private static TurnView turnView(
            ThreadKey thread, String turnId, TurnStatus status, WaitCondition waiting) {
        return new TurnView(thread, turnId, status, 0, 0, null, false, (JsonNode) null, null,
                waiting, null, null);
    }

    private static Interaction interaction(
            String id, String turnId, String kind, String status, boolean automatic) {
        return interaction(id, turnId, kind, status, automatic, DurableJson.value(null));
    }

    private static Interaction interaction(
            String id, String turnId, String kind, String status, boolean automatic, JsonNode call) {
        return new Interaction("main", "run-1", "step-1", id, "req", turnId,
                "interaction:" + id, kind, status, automatic, call);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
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
