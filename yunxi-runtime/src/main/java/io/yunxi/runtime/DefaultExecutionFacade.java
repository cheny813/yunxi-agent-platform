package io.yunxi.runtime;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.runtime.middleware.IntentSignalMiddleware;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 运行时平面。统一执行内核：同时实现 {@link AgentExecutor}（协议无关执行契约）与 {@link ExecutionFacade}
 * （简单协议门面）。所有协议最终经此委托框架 {@link HarnessGateway#runStream} 驱动 Agent，
 * 不演化第二套推理 / 路由语义。
 *
 * <p>会话键映射：网关按 canonicalKey() 派生确定态 sessionId，与客户端 sessionId 解耦但确定，多轮连续；
 * canonicalKey 不含 userId，故将 userId:sessionId 编入 threadId 实现「同用户同会话串行」。</p>
 *
 * <p>租户授权收敛到协议无关的 TenantAccessMiddleware；完整身份由命令 {@code invocation} 字段承载，
 * 内核执行入口统一经 {@link InvocationContext#withContext} 写入订阅链，协议侧不再各自绑定 TenantContext。
 * 整个执行体包进 Flux.defer，保证网关调用与订阅同线程。</p>
 */
public class DefaultExecutionFacade implements AgentExecutor, ExecutionFacade {

    /** 日志器，用于记录真实执行故障的完整堆栈。 */
    private static final Logger log = LoggerFactory.getLogger(DefaultExecutionFacade.class);

    /** 默认通道标识，固定为 web；协议差异由 ProtocolEnvelope 承载，不在此分类。 */
    private static final String CHANNEL = "web";

    /** 协议网关，负责 Agent 查找、身份富化与轮次串行化。 */
    private final HarnessGateway gateway;

    /**
     * 定义存在性谓词：兜底框架网关无 unregister 的边界——已删 Agent 仍留在网关注册表，
     * 执行期据此拒绝。
     */
    private final java.util.function.Predicate<String> agentExists;

    /** 运行中的任务订阅，key 为协议 taskId，供 cancel(taskId) 精确释放；结束即移除。 */
    private final Map<String, Disposable> runningTasks = new ConcurrentHashMap<>();

    /** 带定义存在性谓词的构造器：已删 Agent 即使仍在网关注册表也被拒绝。 */
    public DefaultExecutionFacade(HarnessGateway gateway, java.util.function.Predicate<String> agentExists) {
        this.gateway = gateway;
        this.agentExists = java.util.Objects.requireNonNull(agentExists, "agentExists");
    }

    /** 简单协议门面：使用命令自带的协议信封（适配器构造时已填入），不再另造系统信封丢弃 taskId。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command) {
        return execute(command, command.envelope() != null ? command.envelope() : ProtocolEnvelope.system());
    }

    /** 执行 Agent 命令：先校验 Agent 存在，再把命令翻译为 MsgContext 与消息流后委托网关驱动。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command, ProtocolEnvelope envelope) {
        return Flux.defer(() -> {
            if (!agentExists.test(command.agentId()) || gateway.findAgent(command.agentId()) == null) {
                return Flux.error(new NoSuchAgentException(command.agentId()));
            }
            MsgContext msgContext = new MsgContext(
                    CHANNEL,
                    null,
                    null,
                    turnThreadId(command),
                    null,
                    Map.of("agentId", command.agentId()),
                    command.userId());
            RuntimeContext callerContext = intentCallerContext(command);
            Flux<AgentEvent> stream = gateway.runStream(msgContext, command.messages(), null, callerContext);
            if (envelope.taskId() != null && !envelope.taskId().isBlank()) {
                String taskId = envelope.taskId();
                // Reactor 的 Subscription 不总是 Disposable（如 Flux.empty 的 EmptySubscription），
                // 因此包装为取消句柄：dispose 即 cancel，避免 ClassCastException。
                // doFinally 按句柄身份删除（而非按 key 盲删），避免同 taskId 跨代订阅互相误删。
                final java.util.concurrent.atomic.AtomicReference<org.reactivestreams.Subscription> subscriptionRef =
                        new java.util.concurrent.atomic.AtomicReference<>();
                final java.util.concurrent.atomic.AtomicBoolean disposed =
                        new java.util.concurrent.atomic.AtomicBoolean(false);
                Disposable handle = new Disposable() {
                    @Override
                    public void dispose() {
                        if (disposed.compareAndSet(false, true)) {
                            org.reactivestreams.Subscription s = subscriptionRef.get();
                            if (s != null) {
                                s.cancel();
                            }
                        }
                    }

                    @Override
                    public boolean isDisposed() {
                        return disposed.get();
                    }
                };
                stream = stream.doOnSubscribe(subscription -> {
                            subscriptionRef.set(subscription);
                            runningTasks.put(taskId, handle);
                            if (disposed.get()) {
                                subscription.cancel();
                            }
                        })
                        .doFinally(signal -> runningTasks.remove(taskId, handle));
            }
            // 身份下沉内核：命令携带的完整身份写入订阅链，Middleware 在任意异步边界后读到同一份事实。
            // invocation 为 null（多租户关闭 / 未治理渠道）时透传不绑定，Middleware 按 fail-open 处理。
            return InvocationContext.withContext(stream, command.invocation());
        });
    }

    /** 结算命令终态结果：使用命令自带信封，与 execute 保持同一协议上下文。 */
    @Override
    public Mono<Settle> settle(AgentCommand command) {
        return settle(command, command.envelope() != null ? command.envelope() : ProtocolEnvelope.system());
    }

    /** 带协议信封的结算：执行期错误由 {@link Settle#fromError} 统一映射为终态状态与错误码。 */
    @Override
    public Mono<Settle> settle(AgentCommand command, ProtocolEnvelope envelope) {
        return execute(command, envelope)
                .filter(event -> event instanceof AgentResultEvent)
                .map(event -> ((AgentResultEvent) event).getResult())
                .map(result -> result == null ? "" : result.getTextContent())
                .last("")
                .map(text -> Settle.ok(command, text))
                .onErrorResume(error -> {
                    Settle settle = Settle.fromError(command, error);
                    if (settle.status() == Settle.Status.EXECUTION_ERROR) {
                        log.error("execution failed: agentId={}, userId={}, sessionId={}, description={}",
                                command.agentId(), command.userId(), command.sessionId(),
                                settle.description(), error);
                    }
                    return Mono.just(settle);
                });
    }

    /** 取消协议侧任务：找到运行中订阅则 dispose 并返回 true，任务已结束或不存在返回 false。 */
    @Override
    public Mono<Boolean> cancel(String taskId) {
        if (taskId == null) {
            return Mono.just(false);
        }
        return Mono.fromSupplier(() -> {
            Disposable subscription = runningTasks.remove(taskId);
            if (subscription == null || subscription.isDisposed()) {
                return false;
            }
            // dispose 触发被取消链的 doFinally(clear)，可能在取消线程执行；
            // 取消方（如 A2A cancel 请求）持有自己的身份，须在 dispose 后复原。
            io.yunxi.runtime.tenant.InvocationContext previous =
                    io.yunxi.runtime.tenant.InvocationContext.current();
            try {
                subscription.dispose();
            } finally {
                io.yunxi.runtime.tenant.InvocationContext.attach(previous);
            }
            return true;
        });
    }

    /** 派生网关线程键：将 userId 与 sessionId 编入 threadId，实现「同用户同会话串行」。 */
    private String turnThreadId(AgentCommand command) {
        String sessionId = command.sessionId();
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = command.agentId();
        }
        return (command.userId() == null ? "" : command.userId()) + ":" + sessionId;
    }

    /** 把入口解析出的意图标签封装为网关 callerContext；意图缺失时返回 null，下游选型不受影响。 */
    private RuntimeContext intentCallerContext(AgentCommand command) {
        if (command.intent() == null || command.intent().isBlank()) {
            return null;
        }
        return RuntimeContext.builder()
                .put(IntentSignalMiddleware.CTX_KEY, command.intent().strip())
                .build();
    }
}
