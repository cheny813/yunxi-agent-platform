package io.yunxi.app;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.AguiAgentAdapter;
import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.harness.agent.gateway.SessionTurnGate;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.SessionTurnGuard;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import reactor.core.publisher.Flux;

/**
 * AG-UI 协议入口的会话轮次闸门包裹器：继承框架默认 {@link AguiAgentAdapter}（保留其 AG-UI 事件转换逻辑），
 * 仅覆写 {@code run}，把真实执行包进 yunxi 的 {@link SessionTurnGuard}——与 web / Chat Completions 经
 * {@code DefaultExecutionFacade} 共用同一处取/放闸门逻辑，杜绝 AG-UI 单独实现闸门导致并发语义漂移。
 *
 * <p>轮次键约定与门面一致：{@code userId:threadId}（线程即 AG-UI 会话；userId 缺失退化为 anon，
 * threadId 缺失退化为 agent），保证同一 AG-UI 会话的并发入站被串行化，且不与其他协议的会话相互干扰。</p>
 *
 * <p>租户授权：租户由 {@link YunxiAguiRuntimeContextResolver} 解析并写入 RuntimeContext，
 * 此处取出后做租户 / 应用准入（fail-closed），越权拦截已收敛到协议无关 {@code TenantAccessMiddleware}；
 * 并以 {@link TenantContext#withTenant} 绑定租户（AG-UI 异步线程模型下，租户随 RuntimeContext 数据传递，
 * withTenant 供应 ThreadLocal 供 middleware 跨线程读取）。</p>
 */
public class YunxiGuardedAguiAgentAdapter extends AguiAgentAdapter {

    /** 会话轮次闸门（单机内存后端时为 null，由 SessionTurnGuard 透传）。 */
    private final SessionTurnGate gate;
    /** 租户生命周期服务：run 入口做租户与应用准入。 */
    private final TenantLifecycleService tenantLifecycleService;

    /** 注入 Agent、适配器配置、轮次闸门与租户生命周期服务构造包裹器。 */
    public YunxiGuardedAguiAgentAdapter(Agent agent, AguiAdapterConfig config, SessionTurnGate gate,
            TenantLifecycleService tenantLifecycleService) {
        super(agent, config);
        this.gate = gate;
        this.tenantLifecycleService = tenantLifecycleService;
    }

    /** 租户/应用准入后以 userId:threadId 为轮次键包裹执行，并把租户绑定到 TenantContext。 */
    @Override
    public Flux<AguiEvent> run(RunAgentInput input, RuntimeContext runtimeContext) {
        // 完整身份快照由 Filter 在请求线程产出、经 RuntimeContext 跨异步线程传递；
        // 优先用它做准入与绑定，无快照时回退旧 header 解析（兼容非受管调用方）。
        InvocationContext identity = AguiIdentitySnapshot.from(runtimeContext);
        String tenant = identity != null ? identity.tenantId()
                : (runtimeContext != null ? (String) runtimeContext.get("tenant") : null);
        String app = identity != null ? identity.appId()
                : (runtimeContext != null ? (String) runtimeContext.get("app") : null);
        // 准入闸门在入口同步拒绝非 ACTIVE 租户与停用应用（null 值 fail-open 为 ACTIVE）。
        TenantStatus status = tenantLifecycleService.admit(tenant, app);
        String userId = runtimeContext != null ? runtimeContext.getUserId() : null;
        String threadId = input != null ? input.getThreadId() : null;
        String key = (userId == null ? "anon" : userId) + ":" + (threadId == null ? "agent" : threadId);
        Flux<AguiEvent> inner = SessionTurnGuard.guard(super.run(input, runtimeContext), key, gate);
        // 身份走 InvocationContext.withContext 绑定订阅链（与内核同构）；无快照时维持旧 fail-open 绑定。
        if (identity != null) {
            return InvocationContext.withContext(inner, identity);
        }
        return TenantContext.withTenant(inner, tenant, status);
    }
}
