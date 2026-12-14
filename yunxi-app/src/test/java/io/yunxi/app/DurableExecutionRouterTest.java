package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.message.UserMessage;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentExecutor;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 验证租户级切流在唯一内核边界裁决，同一命令只进入一条执行链。 */
class DurableExecutionRouterTest {

    private AgentExecutor legacy;
    private AgentExecutor durable;
    private AgentExecutor router;
    private DurableCutoverPolicyHolder holder;

    @BeforeEach
    void setUp() {
        legacy = mock(AgentExecutor.class);
        durable = mock(AgentExecutor.class);
        when(legacy.execute(any(), any())).thenReturn(Flux.just(new CustomEvent("legacy")));
        when(durable.execute(any(), any())).thenReturn(Flux.just(new CustomEvent("durable")));
        when(legacy.settle(any(), any())).thenAnswer(invocation ->
                Mono.just(Settle.ok(invocation.getArgument(0), "legacy")));
        when(durable.settle(any(), any())).thenAnswer(invocation ->
                Mono.just(Settle.ok(invocation.getArgument(0), "durable")));
        holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of("t1")));
        router = new DurableExecutionRouter(legacy, durable, holder, new TenantConfig(true, "default"));
    }

    @Test
    void switchedTenantUsesOnlyDurableExecutor() {
        AgentCommand command = command("t1");
        ProtocolEnvelope envelope = envelope();

        assertThat(router.execute(command, envelope).collectList().block().get(0))
                .isInstanceOf(CustomEvent.class);

        verify(durable, times(1)).execute(command, envelope);
        verify(legacy, never()).execute(any(), any());
    }

    @Test
    void unswitchedTenantUsesOnlyLegacyExecutor() {
        AgentCommand command = command("t2");
        ProtocolEnvelope envelope = envelope();

        router.execute(command, envelope).collectList().block();

        verify(legacy, times(1)).execute(command, envelope);
        verify(durable, never()).execute(any(), any());
    }

    @Test
    void unspecifiedTenantFallsBackToDefaultTenantBeforeCutoverDecision() {
        AgentCommand defaultTenantCommand = new AgentCommand(
                "agent-1", "conv-1", "u-1", "session-1", List.of(new UserMessage("hi")),
                Map.of(), Map.of(), Map.of(), null, null, null, null, null, envelope());
        AgentExecutor defaultRouter = new DurableExecutionRouter(legacy, durable,
                new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of("default"))),
                TenantConfig.DISABLED);

        defaultRouter.execute(defaultTenantCommand, envelope()).collectList().block();

        verify(durable, times(1)).execute(any(), any());
        verify(legacy, never()).execute(any(), any());
    }

    @Test
    void cutoverDecisionIsExposedForProtocolAdapters() {
        DurableExecutionRouter concrete = new DurableExecutionRouter(legacy, durable,
                new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of("t1"))),
                new TenantConfig(true, "default"));

        assertThat(concrete.isDurable(new InvocationContext(
                "t1", TenantStatus.ACTIVE, "u-1", null, null, Map.of()))).isTrue();
        assertThat(concrete.isDurable(new InvocationContext(
                "t2", TenantStatus.ACTIVE, "u-1", null, null, Map.of()))).isFalse();
        assertThat(concrete.isDurable(null)).isFalse();
    }

    @Test
    void holderSwap_routesSubsequentCommandsWithoutRebuild() {
        InvocationContext ctx = new InvocationContext(
                "t2", TenantStatus.ACTIVE, "u-1", null, null, Map.of());
        DurableExecutionRouter concrete = new DurableExecutionRouter(legacy, durable, holder,
                new TenantConfig(true, "default"));
        assertThat(concrete.isDurable(ctx)).isFalse();

        holder.set(new DurableCutoverPolicy(false, Set.of("t2")));

        assertThat(concrete.isDurable(ctx)).isTrue();
        assertThat(((AgentExecutor) concrete).execute(command("t2"), envelope()).collectList().block().get(0))
                .isInstanceOf(CustomEvent.class);
        verify(durable, times(1)).execute(any(), any());
        verify(legacy, never()).execute(any(), any());
    }

    @Test
    void cancelFallsBackToLegacyWhenDurableDoesNotOwnTask() {
        when(durable.cancel("task-1")).thenReturn(Mono.just(false));
        when(legacy.cancel("task-1")).thenReturn(Mono.just(true));

        assertThat(router.cancel("task-1").block()).isTrue();

        verify(durable, times(1)).cancel("task-1");
        verify(legacy, times(1)).cancel("task-1");
    }

    private AgentCommand command(String tenantId) {
        InvocationContext invocation = new InvocationContext(
                tenantId, TenantStatus.ACTIVE, "u-1", "app-1", "trace-1", Map.of());
        return new AgentCommand(
                "agent-1", "conv-1", "u-1", "session-1", List.of(new UserMessage("hi")),
                Map.of(), Map.of(), Map.of(), null, null, null, invocation, null, envelope());
    }

    private ProtocolEnvelope envelope() {
        return new ProtocolEnvelope("web", "task-1", "req-1");
    }
}
