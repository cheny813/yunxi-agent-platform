package io.yunxi.app;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.AguiAgentAdapter;
import io.agentscope.core.agui.adapter.AguiAgentAdapterFactory;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** 覆盖框架 AG-UI 适配器工厂：接入统一执行切流与租户准入，Durable 关闭时保持既有路径。 */
@Component
public class YunxiAguiAgentAdapterFactory implements AguiAgentAdapterFactory {

    private final TenantLifecycleService tenantLifecycleService;
    private final ObjectProvider<DurableExecutionRouter> durableRouterProvider;

    public YunxiAguiAgentAdapterFactory(TenantLifecycleService tenantLifecycleService,
            ObjectProvider<DurableExecutionRouter> durableRouterProvider) {
        this.tenantLifecycleService = tenantLifecycleService;
        this.durableRouterProvider = durableRouterProvider;
    }

    @Override
    public AguiAgentAdapter create(Agent agent, AguiAdapterConfig config) {
        return new YunxiGuardedAguiAgentAdapter(
                agent, config, tenantLifecycleService, durableRouterProvider.getIfAvailable());
    }
}
