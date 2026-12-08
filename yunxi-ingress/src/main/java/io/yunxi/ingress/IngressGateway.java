package io.yunxi.ingress;

import io.agentscope.core.event.AgentEvent;
import io.yunxi.intelligence.IntentEngine;
import io.yunxi.intelligence.IntentRequest;
import io.yunxi.intelligence.IntentResolution;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentRouting;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.IngressGate;
import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.Objects;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 入口织面。统一入口网关。聚合并路由 web / A2A / AG-UI / Chat Completions 四种协议，
 * 把协议请求交给对应 {@link ProtocolAdapter} 翻译为 {@link AgentCommand}，再经唯一执行门面
 * {@link ExecutionFacade} 运行；最终把事件流末端的回复文本与 {@link Settle} 回写为协议响应。
 *
 * <p>本类是传输层，不含任何推理语义；所有横切关切统一在运行时装配点（AgentConfigurer）完成。
 */
public class IngressGateway {

    /** 运行时唯一执行门面，承载命令执行与结算。 */
    private final ExecutionFacade executionFacade;

    /** 协议适配器列表，按 protocol 匹配选用。 */
    private final List<ProtocolAdapter> adapters;

    /** 意图引擎，未显式指定 agentId 时推断目标 Agent。 */
    private final IntentEngine intentEngine;

    /** 租户生命周期服务，执行准入判定（非 ACTIVE 租户拒绝）。 */
    private final TenantLifecycleService tenantLifecycleService;
    /** 入口准入闸门，校验租户/应用/Agent 的调用权限。 */
    private final IngressGate ingressGate;

    /** 注入执行门面、协议适配器列表、意图引擎与租户准入闸门（门面与意图引擎不可为空）。 */
    public IngressGateway(ExecutionFacade executionFacade,
            List<ProtocolAdapter> adapters, IntentEngine intentEngine,
            TenantLifecycleService tenantLifecycleService, IngressGate ingressGate) {
        this.executionFacade = Objects.requireNonNull(executionFacade);
        this.adapters = adapters != null ? adapters : List.of();
        this.intentEngine = Objects.requireNonNull(intentEngine);
        this.tenantLifecycleService = Objects.requireNonNull(tenantLifecycleService);
        this.ingressGate = Objects.requireNonNull(ingressGate);
    }

    /**
     * 当前调用的应用身份（appId）来源：入口身份过滤器已把验签后的完整身份绑定到
     * {@link InvocationContext}；本类在请求线程上同步调用，直接读取 ThreadLocal 视图。
     * 未绑定（如调度触发）返回 null，闸门对应用检查按 fail-open 处理。
     */
    private static String currentAppId() {
        InvocationContext invocation = InvocationContext.current();
        return invocation == null ? null : invocation.appId();
    }

    /** 按协议流式执行，透传 AgentScope-Java 事件流。准入闸门在入口同步拒绝非 ACTIVE 租户与应用。 */
    public Flux<AgentEvent> stream(ConversationRequest request) {
        ProtocolAdapter adapter = resolveAdapter(request.getProtocol());
        String tenantId = request.getTenantId();
        // 准入判定先于意图解析：非 ACTIVE 租户 / 停用应用不得触达分类模型，避免为必然被拒的请求付出模型调用。
        // admit 已把带实时 status 的完整身份绑定到 InvocationContext；快照进请求载体随命令透传内核，
        // 协议侧不再单独包裹 TenantContext——身份绑定统一由执行内核承担。
        tenantLifecycleService.admit(tenantId, currentAppId());
        request.setInvocation(InvocationContext.current());
        ConversationRequest resolved = resolveAgentId(request);
        // 前置准入：与 Chat Completions / A2A 共用 IngressGate，拒绝发生在执行流建立之前。
        ingressGate.require(tenantId, currentAppId(), resolved.getAgentId());
        AgentCommand command = adapter.toCommand(resolved);
        return executionFacade.execute(command);
    }

    /** 按协议执行并结算为单一响应（提取末端回复文本）。准入闸门在入口同步拒绝非 ACTIVE 租户与应用。 */
    public Mono<ConversationResponse> complete(ConversationRequest request) {
        ProtocolAdapter adapter = resolveAdapter(request.getProtocol());
        String tenantId = request.getTenantId();
        tenantLifecycleService.admit(tenantId, currentAppId());
        request.setInvocation(InvocationContext.current());
        ConversationRequest resolved = resolveAgentId(request);
        ingressGate.require(tenantId, currentAppId(), resolved.getAgentId());
        AgentCommand command = adapter.toCommand(resolved);
        return executionFacade.settle(command)
                .map(settle -> adapter.toResponse(settle, extractText(settle, command)));
    }

    /**
     * 入口路由：当请求未显式指定 {@code agentId} 时，调用意图引擎（带租户与会话上下文）推断目标
     * Agent 并回填；解析结果（标签 / 置信度 / 来源 / 实体）以结构化 {@link AgentRouting} 承载，
     * 不再写 {@code yunxi.intent.*} 字符串键——避免无消费者死字段污染业务上下文。
     * 显式指定 {@code agentId} 的请求优先级更高，不触发意图解析（避免覆盖调用方明确意图，且零模型调用）。
     */
    private ConversationRequest resolveAgentId(ConversationRequest request) {
        if (request.getAgentId() != null && !request.getAgentId().isBlank()) {
            return request;
        }
        IntentResolution resolution = intentEngine.resolve(
                new IntentRequest(request.getText(), request.getTenantId(), request.getSessionId(), 0));
        if (resolution.hasTarget()) {
            request.setAgentId(resolution.targetAgentId());
        }
        request.setRouting(new AgentRouting(
                resolution.targetAgentId(),
                resolution.label(),
                resolution.confidence(),
                resolution.source().name(),
                resolution.entities()));
        return request;
    }

    /** 按协议标识选出支持的适配器；无匹配时抛 {@link IllegalArgumentException}。 */
    private ProtocolAdapter resolveAdapter(String protocol) {
        for (ProtocolAdapter adapter : adapters) {
            if (adapter.supports(protocol)) {
                return adapter;
            }
        }
        throw new IllegalArgumentException("unsupported protocol: " + protocol);
    }

    /** 优先取结算携带的回复文本，缺失时回退到命令末条消息文本。 */
    private String extractText(Settle settle, AgentCommand command) {
        if (settle.status() == Settle.Status.NO_AGENT) {
            return "";
        }
        // 优先取执行终态携带的 Agent 真实回复；上游未聚合时回退到命令消息。
        if (settle.text() != null && !settle.text().isBlank()) {
            return settle.text();
        }
        return command.messages().isEmpty() ? "" : command.messages().get(command.messages().size() - 1).getTextContent();
    }
}
