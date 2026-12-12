package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.AssistantMessage;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * AG-UI 适配器契约：切流租户把请求翻译成协议无关命令交统一内核，
 * 并把终态结果转成 AG-UI 文本事件；未切流租户保留框架原生执行路径。
 */
class YunxiGuardedAguiAgentAdapterTest {

    @Test
    void runRejectsWhenTenantSuspended() {
        Agent agent = mock(Agent.class);
        when(agent.getAgentId()).thenReturn("a2");
        AguiAdapterConfig config = mock(AguiAdapterConfig.class);

        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("s1", "S").withStatus(TenantStatus.SUSPENDED));

        YunxiGuardedAguiAgentAdapter adapter =
                new YunxiGuardedAguiAgentAdapter(agent, config,
                        new TenantLifecycleService(configCenter), null);

        RuntimeContext ctx = RuntimeContext.builder().userId("u1").put("tenant", "s1").build();
        assertThrows(TenantNotServiceableException.class, () -> adapter.run(null, ctx));
    }

    @Test
    void switchedTenantRunsThroughUnifiedKernelOnly() {
        Agent agent = mock(Agent.class);
        when(agent.getAgentId()).thenReturn("a1");
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(true);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));

        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("t1", "T"));
        YunxiGuardedAguiAgentAdapter adapter = new YunxiGuardedAguiAgentAdapter(
                agent, mock(AguiAdapterConfig.class),
                new TenantLifecycleService(configCenter), router);

        RunAgentInput input = RunAgentInput.builder().threadId("thread-1").runId("run-1").build();
        RuntimeContext ctx = RuntimeContext.builder().userId("u1").put("tenant", "t1").build();
        List<AguiEvent> events = adapter.run(input, ctx).collectList().block();

        assertThat(events).isNotNull();
        assertThat(events).anyMatch(AguiEvent.RunStarted.class::isInstance);
        assertThat(events).anyMatch(event -> event instanceof AguiEvent.TextMessageContent
                && event.toString().contains("kernel-ok"));
        assertThat(events).anyMatch(AguiEvent.RunFinished.class::isInstance);
        verify(router, times(1)).execute(any(AgentCommand.class), any(ProtocolEnvelope.class));
    }

    @Test
    void unswitchedTenantKeepsFrameworkPath() {
        Agent agent = mock(Agent.class);
        when(agent.getAgentId()).thenReturn("a1");
        when(agent.stream(anyList(), any(io.agentscope.core.agent.StreamOptions.class),
                any(RuntimeContext.class))).thenReturn(Flux.empty());
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(false);

        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("t1", "T"));
        YunxiGuardedAguiAgentAdapter adapter = new YunxiGuardedAguiAgentAdapter(
                agent, mock(AguiAdapterConfig.class),
                new TenantLifecycleService(configCenter), router);

        RunAgentInput input = RunAgentInput.builder().threadId("thread-2").runId("run-2").build();
        RuntimeContext ctx = RuntimeContext.builder().userId("u1").put("tenant", "t1").build();
        List<AguiEvent> events = adapter.run(input, ctx).collectList().block();

        assertThat(events).anyMatch(AguiEvent.RunFinished.class::isInstance);
        verify(router, never()).execute(any(AgentCommand.class), any(ProtocolEnvelope.class));
    }

    @Test
    void kernelFailureBecomesAguiRunError() {
        Agent agent = mock(Agent.class);
        when(agent.getAgentId()).thenReturn("a1");
        AguiAdapterConfig config = mock(AguiAdapterConfig.class);
        when(config.isEmitRunFinishedAfterError()).thenReturn(true);
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(true);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenReturn(Flux.error(new IllegalStateException("boom")));

        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("t1", "T"));
        YunxiGuardedAguiAgentAdapter adapter = new YunxiGuardedAguiAgentAdapter(
                agent, config,
                new TenantLifecycleService(configCenter), router);

        RunAgentInput input = RunAgentInput.builder().threadId("thread-3").runId("run-3").build();
        RuntimeContext ctx = RuntimeContext.builder().userId("u1").put("tenant", "t1").build();
        List<AguiEvent> events = adapter.run(input, ctx).collectList().block();

        assertThat(events).anyMatch(AguiEvent.RunError.class::isInstance);
        assertThat(events).anyMatch(AguiEvent.RunFinished.class::isInstance);
    }
}
