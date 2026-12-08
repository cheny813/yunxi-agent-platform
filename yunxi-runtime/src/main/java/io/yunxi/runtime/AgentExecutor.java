package io.yunxi.runtime;

import io.agentscope.core.event.AgentEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 运行时平面。唯一的 Agent 执行契约——所有协议适配器（web / Chat Completions / AG-UI / A2A / IM / 调度）
 * 都通过它驱动 Agent，不再各自实现会话闸门、身份绑定、错误映射。
 *
 * <p>实现是 {@link HarnessGatewayExecutor}（委托框架 HarnessGateway）。{@link ExecutionFacade} 退化为
 * 面向简单协议的薄门面，内部委托本接口。协议特有的 taskId / contextId / 取消由 {@link ProtocolEnvelope}
 * 承载，内核只理解协议无关的命令与事件。</p>
 */
public interface AgentExecutor {

    /**
     * 执行一条命令，流式产出推理事件（含终态结果事件）。执行期错误以 Flux error signal 表达，
     * 由 {@link Settle#fromError(AgentCommand, Throwable)} 统一映射为终态状态与机器可读错误码。
     */
    Flux<AgentEvent> execute(AgentCommand command, ProtocolEnvelope envelope);

    /** 结算命令的终态结果，供同步协议取最终答复。 */
    Mono<Settle> settle(AgentCommand command, ProtocolEnvelope envelope);

    /**
     * 取消协议侧任务。返回是否找到并取消（任务已结束或不存在时返回 false）。
     * 内核实现把 taskId 映射到运行中的订阅并 dispose；不认识的任务返回 false，不抛异常。
     */
    Mono<Boolean> cancel(String taskId);
}
