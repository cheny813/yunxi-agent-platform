package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.ToolContextState;
import java.util.List;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 会话级工具组激活中间件（order=50）。
 *
 * <p>职责（单一）：在每次调用入口，把 {@link SessionToolGroupRegistry} 登记的「yunxi 托管工具组」以
 * {@code ToolContextState.addActivatedGroups}（并集，绝不删除）并入当前会话的 {@code AgentState.toolContext}。
 *
 * <p>这是 AgentScope-Java 工具组原生机制（ToolGroupScope.META + 会话级 {@code AgentState.toolContext} 持久化）的
 * 合法适配层，不是 yunxi 自造的工具组系统——「工具太多」由框架工具组解决，本中间件只负责会话级回写。它只改调用级
 * {@code AgentState}（经 {@code RuntimeContext.resolveAgentState} 取得），绝不触碰共享 toolkit 的可变激活标志，
 * 因此天然并发安全，不会因跨会话共享可变状态而相互覆盖。
 *
 * <p>并集语义保证：已存在的激活组（含框架 / 智能体经 meta tool 管理的）不会被移除，只补齐 build 期 canonical 组；
 * 对「持久化会话的 toolContext 为空或缺失新上线组」这类会触发 Unauthorized 的情形，一次调用即可收敛。
 */
public class SessionToolGroupActivationMiddleware implements MiddlewareBase {

    /** 中间件顺序：50，位于指标计数（90）之内、A2UI prompt（20）之外。 */
    private static final int ORDER = 50;

    /** 工具组登记处，提供各 Agent build 期装配的工具组名。 */
    private final SessionToolGroupRegistry registry;

    /** 基于工具组登记处构造中间件。 */
    public SessionToolGroupActivationMiddleware(SessionToolGroupRegistry registry) {
        this.registry = registry;
    }

    /** 洋葱链层级：50，框架按 order 降序排列（外→内）：位于指标计数（90）之内、A2UI prompt（20）之外。 */
    @Override
    public int order() {
        return ORDER;
    }

    /**
     * 调用入口的会话级工具组补齐：
     * ① 从本地配置镜像取该 Agent 的 build 期工具组（无配置则跳过）；
     * ② 取本次调用作用域的 AgentState（经 resolveAgentState 保证并发安全，不用 agent.getAgentState()）；
     * ③ 以并集语义并入 toolContext 的激活组——只增不删，已激活组（含框架 meta tool 管理的）不受影响。
     * 全程不碰共享 Toolkit 的可变标志，因此跨会话并发安全。
     */
    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // ① 取本 Agent 的 canonical 工具组（build 期登记，本地只读镜像）。
        List<String> groups = registry.planFor(agent.getName());
        if (!groups.isEmpty()) {
            // ② 用调用作用域的 state，避免并发下取到 agent 上的非线程安全共享 state。
            AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
            if (state != null) {
                ToolContextState toolContext = state.getToolContext();
                if (toolContext != null) {
                    // ③ 并集并入：补齐缺失组，不删除任何已激活组。
                    toolContext.addActivatedGroups(groups);
                }
            }
        }
        return next.apply(input);
    }
}
