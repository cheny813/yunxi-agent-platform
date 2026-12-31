package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatUsage;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiScenePolicy;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.definition.UsageRecord;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

/** 账本中间件写入归因五元组（共享解析器策略）测试。 */
class UsageLedgerMiddlewareAttributionTest {

    @AfterEach
    void clear() {
        InvocationContext.clear();
    }

    @Test
    void writesAttributedFieldsFromSharedResolverAndKeepsTraceId() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerAiScenePolicy(new AiScenePolicy("AGENT_CHAT", CostBearerType.ORG,
                ChargeMode.CUSTOMER_BILLABLE, ActorType.END_USER));
        UsageLedgerStore store = mock(UsageLedgerStore.class);
        UsageLedgerMiddleware middleware = new UsageLedgerMiddleware(store,
                new UsageAttributionResolver(configCenter, "yunxi-platform"),
                new UsageLedgerWriter(store));

        InvocationContext.attach(new InvocationContext("t1", null, "u1", "app1", "trace-abc",
                Map.of("org_id", "orgA")));
        AgentInput input = mock(AgentInput.class);
        org.mockito.Mockito.when(input.msgs()).thenReturn(List.of());
        Flux<AgentEvent> out = middleware.onAgent(mock(Agent.class), mock(RuntimeContext.class), input,
                i -> Flux.just(new ModelCallEndEvent("r1", new ChatUsage(10, 5, 0.0))));
        out.collectList().block();

        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store).append(captor.capture());
        UsageRecord row = captor.getValue();
        assertThat(row.sceneCode()).isEqualTo(AiScenes.AGENT_CHAT);
        assertThat(row.costBearerType()).isEqualTo(CostBearerType.ORG);
        assertThat(row.costBearerId()).isEqualTo("orgA");
        assertThat(row.traceId()).isEqualTo("trace-abc");
        assertThat(row.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);
    }

    @Test
    void invalidAttributionDoesNotBreakModelEventStream() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerAiScenePolicy(new AiScenePolicy("AGENT_CHAT", CostBearerType.ORG,
                ChargeMode.CUSTOMER_BILLABLE, null));
        UsageLedgerStore store = mock(UsageLedgerStore.class);
        UsageLedgerMiddleware middleware = new UsageLedgerMiddleware(store,
                new UsageAttributionResolver(configCenter, "yunxi-platform"),
                new UsageLedgerWriter(store));

        InvocationContext.attach(new InvocationContext("t1", null, "u1", "app1", "tr", Map.of()));
        AgentInput input = mock(AgentInput.class);
        org.mockito.Mockito.when(input.msgs()).thenReturn(List.of());
        List<AgentEvent> out = middleware.onAgent(mock(Agent.class), mock(RuntimeContext.class), input,
                i -> Flux.just(new ModelCallEndEvent("r1", new ChatUsage(10, 5, 0.0)))).collectList().block();

        assertThat(out).hasSize(1);
        verify(store, org.mockito.Mockito.never()).append(any());
    }
}
