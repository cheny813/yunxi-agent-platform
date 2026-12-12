package io.yunxi.app;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.AguiAgentAdapter;
import io.agentscope.core.agui.converter.AguiMessageConverter;
import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;

/**
 * AG-UI 协议入口适配器：切流租户把请求翻译成协议无关命令交统一执行内核，
 * 其余租户（Durable 未启用或未切流）保留框架原生执行路径。
 *
 * <p>身份解析仍由 {@link YunxiAguiRuntimeContextResolver} 经平台协议身份解析器完成；
 * 适配器只做准入、租户级判流与 AG-UI 终态事件翻译，不持有第二套推理语义。
 * 轮次串行化由 Durable 执行内核的 lease/fencing 承载，适配器不再装配会话轮次闸门。</p>
 */
public class YunxiGuardedAguiAgentAdapter extends AguiAgentAdapter {

    private final Agent agent;
    private final AguiMessageConverter messageConverter;
    private final AguiAdapterConfig config;
    private final TenantLifecycleService tenantLifecycleService;
    private final DurableExecutionRouter durableRouter;

    /** 注入 Agent、适配器配置、租户生命周期服务与可选统一内核构造适配器。 */
    public YunxiGuardedAguiAgentAdapter(Agent agent, AguiAdapterConfig config,
            TenantLifecycleService tenantLifecycleService, DurableExecutionRouter durableRouter) {
        super(agent, config);
        this.agent = agent;
        this.messageConverter = new AguiMessageConverter();
        this.config = config;
        this.tenantLifecycleService = tenantLifecycleService;
        this.durableRouter = durableRouter;
    }

    /** 租户/应用准入后按租户判流：切流走统一内核，未切流保留框架原生执行路径。 */
    @Override
    public Flux<AguiEvent> run(RunAgentInput input, RuntimeContext runtimeContext) {
        InvocationContext identity = AguiIdentitySnapshot.from(runtimeContext);
        String tenant = identity != null ? identity.tenantId()
                : (runtimeContext != null ? (String) runtimeContext.get("tenant") : null);
        String app = identity != null ? identity.appId()
                : (runtimeContext != null ? (String) runtimeContext.get("app") : null);
        TenantStatus status = tenantLifecycleService.admit(tenant, app);

        Flux<AguiEvent> inner;
        if (durableRouter != null && durableRouter.isDurable(identity)) {
            inner = kernelEvents(input, runtimeContext, identity);
        } else {
            inner = super.run(input, runtimeContext);
        }
        if (identity != null) {
            return InvocationContext.withContext(inner, identity);
        }
        return TenantContext.withTenant(inner, tenant, status);
    }

    /** 把 AG-UI 入站翻译为统一命令，并把终态结果转成 AG-UI 文本事件。 */
    private Flux<AguiEvent> kernelEvents(
            RunAgentInput input, RuntimeContext runtimeContext, InvocationContext identity) {
        String threadId = input == null || input.getThreadId() == null || input.getThreadId().isBlank()
                ? "agent" : input.getThreadId();
        String runId = input == null || input.getRunId() == null || input.getRunId().isBlank()
                ? UUID.randomUUID().toString() : input.getRunId();
        String userId = runtimeContext == null ? null : runtimeContext.getUserId();
        List<Msg> messages = input == null
                ? List.of() : messageConverter.toMsgList(input, resumeInterrupts(runtimeContext));
        AgentCommand command = new AgentCommand(
                agent.getAgentId(), threadId, userId, threadId, messages,
                Map.of(), Map.of(), Map.of(), null, null, null, identity, null,
                new ProtocolEnvelope("agui", runId, runId));

        String messageId = UUID.randomUUID().toString();
        Flux<AguiEvent> body = durableRouter.execute(command, command.envelope())
                .concatMap(event -> textEvents(event, threadId, runId, messageId));
        return Flux.concat(
                        Flux.just(new AguiEvent.RunStarted(threadId, runId, null, input)),
                        body,
                        Flux.just(new AguiEvent.RunFinished(threadId, runId)))
                .onErrorResume(error -> errorEvents(threadId, runId, error));
    }

    private static Flux<AguiEvent> textEvents(
            AgentEvent event, String threadId, String runId, String messageId) {
        if (!(event instanceof AgentResultEvent result) || result.getResult() == null) {
            return Flux.empty();
        }
        String text = result.getResult().getTextContent();
        if (text == null || text.isEmpty()) {
            return Flux.empty();
        }
        return Flux.just(
                new AguiEvent.TextMessageStart(threadId, runId, messageId, "assistant"),
                new AguiEvent.TextMessageContent(threadId, runId, messageId, text),
                new AguiEvent.TextMessageEnd(threadId, runId, messageId));
    }

    /** 把执行异常翻译为 AG-UI 错误事件，并按配置决定是否补发结束事件。 */
    private Flux<AguiEvent> errorEvents(String threadId, String runId, Throwable error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        List<AguiEvent> events = new ArrayList<>();
        events.add(new AguiEvent.RunError(
                threadId, runId, message, "INTERNAL_ERROR", System.currentTimeMillis(), null));
        if (config != null && config.isEmitRunFinishedAfterError()) {
            events.add(new AguiEvent.RunFinished(threadId, runId));
        }
        return Flux.fromIterable(events);
    }

    /** 读取框架约定的恢复中断映射，缺失或类型不符时返回空图。 */
    @SuppressWarnings("unchecked")
    private static Map<String, AguiEvent.Interrupt> resumeInterrupts(RuntimeContext runtimeContext) {
        if (runtimeContext == null) {
            return Map.of();
        }
        Object value = runtimeContext.get(AguiAgentAdapter.RUNTIME_CONTEXT_RESUME_INTERRUPTS_KEY);
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, AguiEvent.Interrupt> interrupts = new LinkedHashMap<>();
        map.forEach((key, item) -> {
            if (key instanceof String id && item instanceof AguiEvent.Interrupt interrupt) {
                interrupts.put(id, interrupt);
            }
        });
        return Map.copyOf(interrupts);
    }
}
