package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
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
import io.yunxi.app.admin.DurableInteractionTimeoutSweeper;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * HITL 待审交互超时兜底：等待起点唯一来源是框架事件日志最新 {@code turn.waiting} 事件的
 * occurredAt；超 SLA 的 pending 人工交互经框架原生 RESPOND 自动拒绝（approved=false，
 * requestId 稳定派生保幂等）；每次动作落审计与计数器；配置默认 0 = 关闭零行为；
 * 事件不可得 / automatic 交互一律不动；框架拒绝（已应答等）如实记 FAILURE 不换键重试。
 */
class DurableInteractionTimeoutSweeperTest {

    private final DurableRuntime runtime = mock(DurableRuntime.class);
    private final SessionBackend backend = mock(SessionBackend.class);
    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final RecordingMetrics metrics = new RecordingMetrics();
    private final AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();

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

    @BeforeEach
    void setUp() {
        when(runtime.backend()).thenReturn(backend);
        when(configCenter.listTenants()).thenReturn(List.of(Tenant.active("tenant-a", "租户 A")));
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenReturn(new CommandReceipt("timeout-deny:turn-1:i-1", "turn-1", "respond",
                        "accepted", null));
    }

    @Test
    void expiredInteractionIsDeniedViaFrameworkRespond() {
        stubWaitingInteraction(3600_000L);
        DurableInteractionTimeoutSweeper sweeper = sweeper(60L);

        sweeper.sweepForExpiredInteractions();

        ArgumentCaptor<ControlCommand> command = ArgumentCaptor.forClass(ControlCommand.class);
        verify(backend).control(eq(new ThreadKey(new SessionKey("tenant-a", "chat-1"), "main")),
                command.capture());
        assertThat(command.getValue().kind()).isEqualTo(ControlKind.RESPOND);
        assertThat(command.getValue().target()).isEqualTo("i-1");
        assertThat(command.getValue().turnId()).isEqualTo("turn-1");
        assertThat(command.getValue().requestId()).isEqualTo("timeout-deny:turn-1:i-1");
        assertThat(command.getValue().value().asBoolean()).isFalse();
        assertThat(metrics.counters.get("durable.interaction.timeout.accepted")).isEqualTo(1L);
        assertThat(audit.get().action()).isEqualTo("durable.interaction.timeout");
        assertThat(audit.get().tenantId()).isEqualTo("tenant-a");
        assertThat(audit.get().outcome()).isEqualTo("SUCCESS");
        assertThat(audit.get().payload()).containsEntry("interactionId", "i-1");
    }

    @Test
    void freshInteractionIsNotDenied() {
        stubWaitingInteraction(1_000L);
        sweeper(60L).sweepForExpiredInteractions();

        verify(backend, never()).control(any(), any());
        assertThat(metrics.counters.isEmpty()).isTrue();
    }

    @Test
    void disabledByDefaultDoesNothing() {
        stubWaitingInteraction(3600_000L);
        sweeper(0L).sweepForExpiredInteractions();

        verify(backend, never()).listSessions(any(), any(), anyInt());
        assertThat(metrics.counters.isEmpty()).isTrue();
    }

    @Test
    void runtimeAbsentDoesNothing() {
        stubWaitingInteraction(3600_000L);
        new DurableInteractionTimeoutSweeper(providerOf(null), configCenter, auditProvider,
                metricsProvider, 60L).sweepForExpiredInteractions();

        verify(backend, never()).listSessions(any(), any(), anyInt());
    }

    @Test
    void automaticInteractionsAreSkipped() {
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        stubSession(session);
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(turnView(thread, "turn-1",
                        TurnStatus.WAITING, new WaitCondition("interaction:i-1", 0))), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                new Interaction("main", "run-1", "step-1", "i-1", "req", "turn-1",
                        "interaction:i-1", "confirmation", "pending", true,
                        DurableJson.value(null))));
        stubWaitingSince(thread, "turn-1", System.currentTimeMillis() - 3600_000L);

        sweeper(60L).sweepForExpiredInteractions();

        verify(backend, never()).control(any(), any());
    }

    @Test
    void unknownWaitingSinceIsNotDenied() {
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        stubSession(session);
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(turnView(thread, "turn-1",
                        TurnStatus.WAITING, new WaitCondition("interaction:i-1", 0))), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1")));
        when(backend.eventsBefore(eq(thread), isNull(), anyInt()))
                .thenReturn(new EventPage(List.of(), null, "", "0", "0"));

        sweeper(60L).sweepForExpiredInteractions();

        verify(backend, never()).control(any(), any());
    }

    @Test
    void frameworkRejectionIsAuditedAndNotRetriedWithNewRequestId() {
        stubWaitingInteraction(3600_000L);
        when(backend.control(any(ThreadKey.class), any(ControlCommand.class)))
                .thenThrow(new DurableException(DurableException.Code.CONFLICT, "already responded"));

        assertThatCode(() -> sweeper(60L).sweepForExpiredInteractions()).doesNotThrowAnyException();

        verify(backend, times(1)).control(any(), any());
        assertThat(metrics.counters.get("durable.interaction.timeout.rejected")).isEqualTo(1L);
        assertThat(audit.get().outcome()).isEqualTo("FAILURE");
    }

    @Test
    void requestIdIsStableAcrossSweepsForTheSameInteraction() {
        stubWaitingInteraction(3600_000L);
        DurableInteractionTimeoutSweeper sweeper = sweeper(60L);
        sweeper.sweepForExpiredInteractions();
        sweeper.sweepForExpiredInteractions();

        ArgumentCaptor<ControlCommand> command = ArgumentCaptor.forClass(ControlCommand.class);
        verify(backend, times(2)).control(any(), command.capture());
        assertThat(command.getAllValues().get(0).requestId())
                .isEqualTo(command.getAllValues().get(1).requestId());
    }

    private DurableInteractionTimeoutSweeper sweeper(long timeoutSeconds) {
        return new DurableInteractionTimeoutSweeper(runtimeProvider, configCenter, auditProvider,
                metricsProvider, timeoutSeconds);
    }

    private void stubWaitingInteraction(long occurredAtOffsetMillis) {
        SessionKey session = new SessionKey("tenant-a", "chat-1");
        stubSession(session);
        ThreadKey thread = new ThreadKey(session, "main");
        when(backend.turns(eq(thread), any(), anyInt()))
                .thenReturn(new TurnPage(List.of(turnView(thread, "turn-1",
                        TurnStatus.WAITING, new WaitCondition("interaction:i-1", 0))), null));
        when(backend.interactions(eq(thread), eq("turn-1"))).thenReturn(List.of(
                interaction("i-1")));
        stubWaitingSince(thread, "turn-1", System.currentTimeMillis() - occurredAtOffsetMillis);
    }

    private void stubSession(SessionKey session) {
        when(backend.listSessions(eq("tenant-a"), any(), anyInt()))
                .thenReturn(new SessionPage(
                        List.of(new SessionView(session, "main", Lifecycle.OPEN, null)), null));
        when(backend.threads(eq(session), any(), anyInt()))
                .thenReturn(new ThreadPage(List.of(threadView(
                        new ThreadKey(session, "main"))), null));
    }

    private void stubWaitingSince(ThreadKey thread, String turnId, long occurredAt) {
        when(backend.eventsBefore(eq(thread), isNull(), anyInt())).thenReturn(new EventPage(
                List.of(new PublicEvent("1", "e-1", thread.session(), thread.threadId(), turnId,
                        null, null, "1", "c-1", occurredAt, "turn.waiting",
                        DurableJson.value(null))),
                null, "", "0", "1"));
    }

    private static TurnView turnView(
            ThreadKey thread, String turnId, TurnStatus status, WaitCondition waiting) {
        return new TurnView(thread, turnId, status, 0, 0, null, false, (JsonNode) null, null,
                waiting, null, null);
    }

    private static Interaction interaction(String id) {
        return new Interaction("main", "run-1", "step-1", id, "req", "turn-1",
                "interaction:" + id, "confirmation", "pending", false, DurableJson.value(null));
    }

    private static ThreadView threadView(ThreadKey key) {
        return new ThreadView(
                new ThreadSpec(key, new ThreadBinding("yunxi-durable-harness", "agent-1", "v1")),
                Lifecycle.OPEN);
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
