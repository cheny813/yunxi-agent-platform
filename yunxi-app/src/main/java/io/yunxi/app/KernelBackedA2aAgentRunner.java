package io.yunxi.app;

import io.agentscope.core.a2a.server.executor.runner.AgentRequestOptions;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentExecutor;
import io.yunxi.runtime.ProtocolEnvelope;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * A2A 协议薄适配器：实现框架 {@link AgentRunner}，只做"A2A 消息 → yunxi 执行请求"翻译，
 * 再委托统一执行内核 {@link AgentExecutor}。会话串行、身份富化、错误映射全部由内核承担，
 * 本类不取裸 ReActAgent delegate、不重建推理语义。
 */
public class KernelBackedA2aAgentRunner implements AgentRunner {

    /** 日志器，用于记录取消任务失败（框架 stop 无错误回传通道，不得冒泡）。 */
    private static final Logger log = LoggerFactory.getLogger(KernelBackedA2aAgentRunner.class);

    /** Agent 唯一标识，作为执行请求的 agentId。 */
    private final String agentId;
    /** Agent 展示名，供框架构建 AgentCard。 */
    private final String agentName;
    /** Agent 职责描述，供框架构建 AgentCard。 */
    private final String agentDescription;
    /** 统一执行内核。 */
    private final AgentExecutor executor;

    /** 以 Agent 标识、展示信息与统一内核构造 A2A Runner。 */
    public KernelBackedA2aAgentRunner(String agentId, String agentName, String agentDescription,
            AgentExecutor executor) {
        this.agentId = agentId;
        this.agentName = agentName;
        this.agentDescription = agentDescription;
        this.executor = executor;
    }

    /** 框架构建 AgentCard 时取用的 Agent 名称。 */
    @Override
    public String getAgentName() {
        return agentName;
    }

    /** 框架构建 AgentCard 时取用的 Agent 职责描述。 */
    @Override
    public String getAgentDescription() {
        return agentDescription;
    }

    /** 把 A2A 请求消息与 options 翻译为内核命令与协议信封，委托内核执行。 */
    @Override
    public Flux<AgentEvent> streamEvents(List<Msg> requestMessages, AgentRequestOptions options) {
        AgentCommand command = new AgentCommand(
                agentId,
                options.getSessionId(),
                options.getUserId(),
                options.getSessionId(),
                requestMessages,
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                io.yunxi.runtime.tenant.InvocationContext.current(),
                null,
                new ProtocolEnvelope("a2a", options.getTaskId(),
                        java.util.UUID.randomUUID().toString()));
        // 身份由 IdentityAwareA2aExecutor 在框架 executor 线程从入站 headers 显式重建并 attach，
        // 随 command.invocation 下沉内核，与其余三协议同构。
        return executor.execute(command, command.envelope());
    }

    /** 取消任务：委托内核按 taskId 精确释放运行中订阅；框架 stop 无错误回传通道，失败仅记 WARN 不冒泡。 */
    @Override
    public void stop(String taskId) {
        executor.cancel(taskId)
                .doOnError(error -> log.warn("[A2A] 取消任务失败 taskId={}: {}", taskId, error.getMessage()))
                .onErrorComplete()
                .subscribe();
    }
}
