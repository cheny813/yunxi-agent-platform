package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * Durable 执行边界的身份恢复中间件。
 *
 * <p>Durable worker 线程执行 turn 时没有入站请求的 Reactor 上下文，协议入口写入的身份
 * {@link InvocationContext} 无法经 ThreadLocal 传播到执行链。框架 adapter 的 Builder 工厂
 * 在构建调用实例前把会话元数据中恢复出的身份写入 {@link RuntimeContext} typed bag
 * （键 {@link #CONTEXT_KEY}）；本中间件在 onAgent 最外层读取该键，经
 * {@link InvocationContext#withContext} 把身份写回订阅链，使下游配额、调用者策略与审计
 * 中间件读到入站事实。
 *
 * <p>非 Durable 路径 typed bag 无该键（legacy 执行链的身份由入口经 withContext 写入），
 * 本中间件直接透传，零行为变化。
 */
public final class DurableInvocationContextMiddleware implements MiddlewareBase {

    /** RuntimeContext typed bag 中承载恢复身份的键；由 Durable Builder 工厂写入。 */
    public static final String CONTEXT_KEY = "yunxi.durable.invocation";

    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_AGENT);
    }

    /** 最外层执行：先恢复身份，再放行下游中间件链。 */
    @Override
    public int order() {
        return 1000;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        Object restored = ctx.get(CONTEXT_KEY);
        if (!(restored instanceof InvocationContext invocation)) {
            return next.apply(input);
        }
        return InvocationContext.withContext(next.apply(input), invocation);
    }
}
