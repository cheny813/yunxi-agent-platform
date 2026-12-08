package io.yunxi.app;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.harness.agent.gateway.SessionTurnGate;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * AG-UI 适配器契约：run 入口从 RuntimeContext 取租户后经 TenantLifecycleService.admit 拒绝
 * SUSPENDED / ARCHIVED 租户（fail-closed）；Agent 越权拦截已收敛到协议无关 TenantAccessMiddleware。
 */
class YunxiGuardedAguiAgentAdapterTest {

    @Test
    void runRejectsWhenTenantSuspended() {
        Agent agent = Mockito.mock(Agent.class);
        Mockito.when(agent.getAgentId()).thenReturn("a2");
        AguiAdapterConfig config = Mockito.mock(AguiAdapterConfig.class);
        SessionTurnGate gate = Mockito.mock(SessionTurnGate.class);

        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("s1", "S").withStatus(TenantStatus.SUSPENDED));

        YunxiGuardedAguiAgentAdapter adapter =
                new YunxiGuardedAguiAgentAdapter(agent, config, gate,
                        new TenantLifecycleService(configCenter));

        RuntimeContext ctx = RuntimeContext.builder().userId("u1").put("tenant", "s1").build();
        assertThrows(TenantNotServiceableException.class, () -> adapter.run(null, ctx));
    }
}
