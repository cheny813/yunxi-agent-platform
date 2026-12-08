package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.TenantAccessGuard;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 租户准入中间件：执行期纵深兜底，与协议入口的前置判定共用 {@link TenantAccessGuard} 单一策略。
 *
 * <p>身份来源是 {@link TenantContext#current()}（委托 {@link InvocationContext}）——由各入口在订阅链上绑定：
 * web / Chat Completions / AG-UI / A2A 经治理过滤器，IM 渠道经归一网关。入口已在流建立前做过同一判定，
 * 本中间件防止绕过 Controller 的内部调用（subagent / 调度）进入执行。</p>
 *
 * <p>未绑定租户（多租户关闭 / 未治理渠道）fail-open 透传，与 Guard 的 null-tenant 语义一致。</p>
 *
 * <p>Agent 分配判断使用网关传入的平台逻辑 agentId（{@code MsgContext.extra.agentId}），而非框架
 * {@code HarnessAgent#getAgentId()} 的内部实例标识；两者不在同一命名空间，混用会把已授权 Agent 误判为越权。</p>
 */
public final class TenantAccessMiddleware implements MiddlewareBase {

    /** 租户准入守卫：与协议入口前置判定共用单一策略。 */
    private final TenantAccessGuard guard;

    /** 注入租户准入守卫构造中间件。 */
    public TenantAccessMiddleware(TenantAccessGuard guard) {
        this.guard = guard;
    }

    /** 只挂 Agent 调用入口扩展点。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_AGENT);
    }

    /** 位于韧性（200）之内、配额（100）之外：拒绝先于配额计数，不污染配额数据。 */
    @Override
    public int order() {
        return 150;
    }

    /** 从身份上下文取租户/应用，调用 Guard 判定；拒绝时抛对应异常，放行则继续链。 */
    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        InvocationContext identity = InvocationContext.current();
        String tenant = identity != null ? identity.tenantId() : TenantContext.current();
        String app = identity != null ? identity.appId() : null;
        // 始终调用 Guard：tenant=null 时 Guard 的租户/分配检查 fail-open，但应用状态检查仍生效——
        // 不能因为无租户就跳过"已停用的应用"（纵深兜底必须覆盖 tenant=null + app 绑定的调用）。
        String agentId = resolveAllocationAgentId(ctx, agent);
        TenantAccessGuard.Result result = guard.authorize(tenant, app, agentId);
        switch (result.decision()) {
            case ALLOW:
                return next.apply(input);
            case DENY_TENANT:
                throw new TenantNotServiceableException(tenant, result.tenantStatus());
            case DENY_APP:
                throw new io.yunxi.runtime.tenant.ApplicationNotServiceableException(app, result.appStatus());
            case DENY_NO_AGENT:
            default:
                throw new NoSuchAgentException(agentId);
        }
    }

    /** 优先取网关写入的平台逻辑 agentId；非网关内部调用回退框架实例 ID。 */
    private static String resolveAllocationAgentId(RuntimeContext ctx, Agent agent) {
        MsgContext msgContext = ctx == null ? null : ctx.get("msgContext", MsgContext.class);
        String logicalId = msgContext == null || msgContext.extra() == null
                ? null : msgContext.extra().get("agentId");
        return logicalId != null && !logicalId.isBlank() ? logicalId : agent.getAgentId();
    }
}
