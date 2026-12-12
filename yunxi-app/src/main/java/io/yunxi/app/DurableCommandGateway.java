package io.yunxi.app;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableMessages;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableSession;
import io.agentscope.durable.DurableThread;
import io.agentscope.durable.DurableTurn;
import io.agentscope.durable.DurableTypes.EventFilter;
import io.agentscope.durable.DurableTypes.PublicEvent;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTypes.TurnView;
import io.agentscope.durable.EventStreamOptions;
import io.agentscope.durable.SessionStreamEvent;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentExecutor;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import io.yunxi.observability.MetricRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 统一执行内核的 Durable 网关：把协议无关的 {@link AgentCommand} 翻译为 Durable submit / stream / cancel。
 * 所有 Turn 状态归 Durable 所有；本网关只做身份映射、稳定 requestId 幂等与事件 / 终态翻译。
 * 关键运行时事件落平台计数器（租约冲突 / 恢复幂等命中 / WAITING / 终态），与 admin 审计、
 * 轨迹（CustomEvent 携带 turnId 等关联键）构成同一次执行的三视角观测。
 */
public final class DurableCommandGateway implements AgentExecutor, ExecutionFacade {

    /** taskId → Durable Turn 标识；仅承载取消所需的路由，不持有执行状态。 */
    private record TurnRef(SessionKey session, String threadId, String turnId) {
        ThreadKey threadKey() {
            return new ThreadKey(session, threadId);
        }
    }

    /** 事件流中计入指标的 Turn 事件类型（有界集合，避免指标名随框架事件类型无界膨胀）。 */
    private static final Set<String> COUNTED_EVENT_TYPES = Set.of(
            "turn.succeeded", "turn.failed", "turn.cancelled", "turn.waiting");

    private final DurableRuntime runtime;
    private final TenantConfig tenantConfig;
    private final MetricRegistry metrics;
    private final Map<String, TurnRef> tasks = new ConcurrentHashMap<>();

    public DurableCommandGateway(DurableRuntime runtime, TenantConfig tenantConfig, MetricRegistry metrics) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.tenantConfig = Objects.requireNonNull(tenantConfig, "tenantConfig");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /** 无信封执行入口：使用命令自带信封，缺失时补系统信封。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command) {
        return execute(command, command.envelope() != null ? command.envelope() : ProtocolEnvelope.system());
    }

    /** Durable 执行入口：按租户命名空间与会话键提交 Turn，并回放事件流。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command, ProtocolEnvelope envelope) {
        return Flux.defer(() -> {
            String agentId = Objects.requireNonNull(command.agentId(), "agentId");
            String namespace = DurableTenantResolver.resolve(command, tenantConfig);
            String sessionId = firstNonBlank(command.sessionId(), command.conversationId(), agentId);
            SessionKey key = new SessionKey(namespace, sessionId);
            DurableSession session = session(key, agentId, command.invocation());
            DurableThread thread = session.mainThread();
            String requestId = requestId(envelope);
            metrics.incrementCounter("durable.turn.submitted");
            DurableTurn turn;
            try {
                turn = thread.submit(requestId, input(command));
            } catch (io.agentscope.durable.DurableException conflict) {
                if (conflict.code() == io.agentscope.durable.DurableException.Code.CONFLICT) {
                    // 同 requestId 重复提交：幂等命中（恢复 / 重试路径），非错误，单独计数可观测。
                    metrics.incrementCounter("durable.turn.conflict");
                }
                throw conflict;
            }

            String taskId = envelope != null ? envelope.taskId() : null;
            TurnRef taskRef = null;
            if (taskId != null && !taskId.isBlank()) {
                taskRef = new TurnRef(key, thread.key().threadId(), turn.turnId());
                tasks.put(taskId, taskRef);
            }
            Flux<AgentEvent> stream = terminal(turn)
                    ? terminalEvents(turn)
                    : events(session, thread, turn.turnId());
            Flux<AgentEvent> result = InvocationContext.withContext(stream, command.invocation());
            if (taskRef != null) {
                result = result
                        .doOnTerminate(() -> tasks.remove(taskId))
                        .doOnCancel(() -> tasks.remove(taskId));
            }
            return result;
        });
    }

    /** 无信封结算入口：使用命令自带信封，缺失时补系统信封。 */
    @Override
    public Mono<Settle> settle(AgentCommand command) {
        return settle(command, command.envelope() != null ? command.envelope() : ProtocolEnvelope.system());
    }

    /** 取执行流终态文本并映射为统一结算结果，执行错误按统一错误码返回。 */
    @Override
    public Mono<Settle> settle(AgentCommand command, ProtocolEnvelope envelope) {
        return execute(command, envelope)
                .filter(AgentResultEvent.class::isInstance)
                .map(AgentResultEvent.class::cast)
                .map(event -> event.getResult() == null ? "" : event.getResult().getTextContent())
                .last("")
                .map(text -> Settle.ok(command, text))
                .onErrorResume(error -> Mono.just(Settle.fromError(command, error)));
    }

    /** 按协议 taskId 取消运行中的 Turn；未登记或已结束时返回 false。 */
    @Override
    public Mono<Boolean> cancel(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Mono.just(false);
        }
        return Mono.fromSupplier(() -> {
            TurnRef ref = tasks.remove(taskId);
            if (ref == null) {
                return false;
            }
            runtime.backend().cancel(ref.threadKey(), ref.turnId(), "cancel:" + taskId);
            return true;
        });
    }

    /** 入站固定的 requestId 是 Durable 幂等准入键；不得由消息内容推导。 */
    private static String requestId(ProtocolEnvelope envelope) {
        return envelope != null && envelope.requestId() != null && !envelope.requestId().isBlank()
                ? envelope.requestId()
                : ProtocolEnvelope.system().requestId();
    }

    /**
     * 创建或复用 Durable 会话；身份在会话创建时写入会话元数据（持久化载体），
     * 已存在的会话不重写，身份随会话归属冻结。
     */
    private DurableSession session(SessionKey key, String agentId, InvocationContext identity) {
        try {
            return runtime.getSession(key);
        } catch (io.agentscope.durable.DurableException missing) {
            if (missing.code() != io.agentscope.durable.DurableException.Code.NOT_FOUND) {
                throw missing;
            }
            return runtime.createSession(key, agentId, DurableSessionIdentity.toMetadata(identity));
        }
    }

    /**
     * 把命令消息映射为框架原生 Input：框架 adapter 把 Input 的 content 块作为本轮用户消息，
     * 这里逐消息抽取文本内容（每条消息一个 Text 块），不注入任何协议信封 JSON。
     */
    private static DurableMessages.Input input(AgentCommand command) {
        List<DurableMessages.Content> content = new java.util.ArrayList<>();
        for (io.agentscope.core.message.Msg message : command.messages()) {
            String value = message.getTextContent();
            if (value != null && !value.isEmpty()) {
                content.add(new DurableMessages.Text(value));
            }
        }
        if (content.isEmpty()) {
            content.add(new DurableMessages.Text(""));
        }
        return new DurableMessages.Input("1", content);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        throw new IllegalArgumentException("AgentCommand has no session identity");
    }

    /** Turn 是否处于终态，终态直接回放结果而不订阅事件流。 */
    private static boolean terminal(DurableTurn turn) {
        return turn.status().status().terminal();
    }

    /** 已结束的 Turn 直接回放终态，不再订阅事件流。 */
    private static Flux<AgentEvent> terminalEvents(DurableTurn turn) {
        TurnView view = turn.status();
        if (view.status() == TurnStatus.SUCCEEDED) {
            return Flux.just(new AgentResultEvent(new AssistantMessage(text(view))));
        }
        return Flux.error(new IllegalStateException("Durable turn " + view.status()));
    }

    /** 把 Durable 已提交事件流转成 AgentEvent，终态事件转成结果 / 错误信号。 */
    private Flux<AgentEvent> events(
            DurableSession session, DurableThread thread, String turnId) {
        return Flux.create(sink -> {
            AtomicBoolean finished = new AtomicBoolean();
            EventFilter filter = new EventFilter(thread.key().threadId(), turnId, null);
            AutoCloseable subscription = session.subscribeEvents(
                    filter, EventStreamOptions.defaults(), event -> {
                        if (!(event instanceof SessionStreamEvent.Committed committed)) {
                            return;
                        }
                        PublicEvent durable = committed.event();
                        if (!turnId.equals(durable.turnId())) {
                            return;
                        }
                        if (COUNTED_EVENT_TYPES.contains(durable.type())) {
                            metrics.incrementCounter("durable.turn." + durable.type().substring("turn.".length()));
                        }
                        sink.next(new CustomEvent("durable." + durable.type(), Map.of(
                                "turnId", turnId,
                                "type", durable.type(),
                                "data", DurableJson.convert(durable.data(), Object.class))));
                        if (isTerminal(durable.type()) && finished.compareAndSet(false, true)) {
                            TurnView view = thread.getTurn(turnId).status();
                            if (view.status() == TurnStatus.SUCCEEDED) {
                                sink.next(new AgentResultEvent(new AssistantMessage(text(view))));
                                sink.complete();
                            } else if (view.status().terminal()) {
                                sink.error(new IllegalStateException("Durable turn " + view.status()));
                            }
                        }
                    });
            sink.onDispose(() -> {
                try {
                    subscription.close();
                } catch (Exception ignored) {
                    // 关闭订阅失败不影响 Turn 状态，Durable 仍保留已提交事件。
                }
            });
        });
    }

    private static boolean isTerminal(String eventType) {
        return "turn.succeeded".equals(eventType)
                || "turn.failed".equals(eventType)
                || "turn.cancelled".equals(eventType)
                || "turn.converted".equals(eventType);
    }

    /** 终态输出按框架 wire 形态读取：assistant 消息的 content[].text。 */
    private static String text(TurnView view) {
        com.fasterxml.jackson.databind.JsonNode output = view.output();
        if (output == null || output.isNull()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (com.fasterxml.jackson.databind.JsonNode block : output.path("content")) {
            String value = block.path("text").asText(null);
            if (value != null) {
                text.append(value);
            }
        }
        return text.toString();
    }
}
