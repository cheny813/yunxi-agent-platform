package io.yunxi.app.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.TenantAccessGuard;
import io.yunxi.runtime.TenantAgentAllocationService;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/** 租户准入中间件契约：按租户状态与 Agent 分配做 fail-closed，未绑定租户透传。 */
class TenantAccessMiddlewareTest {

    private Agent agent;
    private AgentInput input;
    private RuntimeContext ctx;
    private ConfigCenter config;
    private TenantLifecycleService lifecycle;
    private TenantAgentAllocationService allocation;

    @BeforeEach
    void setUp() {
        agent = mock(Agent.class);
        when(agent.getAgentId()).thenReturn("a1");
        input = mock(AgentInput.class);
        ctx = mock(RuntimeContext.class);
        config = new InMemoryConfigCenter();
        lifecycle = new TenantLifecycleService(config);
        allocation = new TenantAgentAllocationService(config);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private TenantAccessMiddleware middleware() {
        return new TenantAccessMiddleware(new TenantAccessGuard(lifecycle, allocation, config));
    }

    private List<AgentEvent> run(TenantAccessMiddleware m) {
        Function<AgentInput, Flux<AgentEvent>> next = i -> Flux.just(mock(AgentEvent.class));
        return m.onAgent(agent, ctx, input, next).collectList().block();
    }

    @Test
    void onlyOnAgentPoint() {
        assertThat(middleware().activePoints())
                .containsExactly(io.agentscope.core.middleware.MiddlewareBase.ExtensionPoint.ON_AGENT);
    }

    @Test
    void noTenant_passesThrough() {
        // 无租户时 Guard 的租户/分配检查 fail-open，执行链照常运行；app 状态检查仍由 Guard 统一处理。
        assertThat(run(middleware())).hasSize(1);
    }

    @Test
    void activeTenant_allowedAgent_passesThrough() {
        config.registerTenant(Tenant.active("t1", "t1"));
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a1")), Set.of()));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        assertThat(run(middleware())).hasSize(1);
    }

    @Test
    void suspendedTenant_rejectedBeforeExecution() {
        config.registerTenant(Tenant.active("t1", "t1").withStatus(TenantStatus.SUSPENDED));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        @SuppressWarnings("unchecked")
        Function<AgentInput, Flux<AgentEvent>> next = mock(Function.class);
        when(next.apply(input)).thenReturn(Flux.just(mock(AgentEvent.class)));
        assertThatThrownBy(() -> middleware().onAgent(agent, ctx, input, next).collectList().block())
                .isInstanceOf(TenantNotServiceableException.class);
        verify(next, never()).apply(input);
    }

    @Test
    void identityFromReactorChain_survivesAsyncBoundaryAndRejects() {
        config.registerTenant(Tenant.active("t1", "t1"));
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a2")), Set.of()));
        TenantAccessMiddleware m = middleware();
        Flux<AgentEvent> guarded = Flux.defer(() -> m.onAgent(agent, ctx, input,
                i -> Flux.just(mock(io.agentscope.core.event.AgentEvent.class))
                        .publishOn(Schedulers.boundedElastic())));

        assertThatThrownBy(() -> TenantContext.withTenant(guarded, "t1").collectList().block())
                .isInstanceOf(NoSuchAgentException.class);
    }

    @Test
    void gatewayLogicalAgentId_usedForAllocationInsteadOfFrameworkAgentId() {
        config.registerTenant(Tenant.active("t1", "t1"));
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a1")), Set.of()));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        when(agent.getAgentId()).thenReturn("harness-uuid");

        RuntimeContext logicalCtx = RuntimeContext.builder()
                .put("msgContext", new MsgContext("web", null, null, null, null, Map.of("agentId", "a1")))
                .build();
        Function<AgentInput, Flux<AgentEvent>> next = i -> Flux.just(mock(AgentEvent.class));

        assertThat(middleware().onAgent(agent, logicalCtx, input, next).collectList().block())
                .hasSize(1);
    }

    @Test
    void tenantNotAllocatedAgent_rejected() {
        config.registerTenant(Tenant.active("t1", "t1"));
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a2")), Set.of()));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        assertThatThrownBy(() -> run(middleware()))
                .isInstanceOf(NoSuchAgentException.class);
    }
}
