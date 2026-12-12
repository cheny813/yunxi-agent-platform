package io.yunxi.app.im;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.Gateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import io.agentscope.harness.agent.gateway.channel.OutboundAddress;
import io.yunxi.app.DurableExecutionRouter;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Gateway 装饰器：渠道身份归一成功后，受治理渠道的入站消息一律翻译为协议无关命令交统一执行内核，
 * 切流与否只由内核内部按租户裁决；未治理身份或内核未装配时直接委托真实网关，保持零行为变化。
 * 统一内核路径的当次回复由渠道自身回包地址完成；框架网关维护的会话级唤醒与主动播报路由属于
 * 既有执行链的生命周期，不随统一内核保留。
 */
public final class IdentityNormalizingGateway implements Gateway {

    /** 被装饰的真实渠道网关，未治理身份走此委托链。 */
    private final Gateway delegate;

    /** 渠道身份归一器，把外部渠道账号解析为平台统一用户与租户。 */
    private final ChannelIdentityNormalizer normalizer;

    /** 租户生命周期服务，构造完整身份时读取租户实时状态。 */
    private final TenantLifecycleService lifecycle;

    /** 统一执行内核；未装配时渠道保持直连，避免改变无内核部署形态。 */
    private final DurableExecutionRouter durableRouter;

    /** 入站消息未显式指定 Agent 时使用的默认 Agent 标识。 */
    private final String defaultAgentId;

    /** 构造网关装饰器，注入真实网关、身份归一器、租户状态服务与统一执行内核。 */
    public IdentityNormalizingGateway(Gateway delegate, ChannelIdentityNormalizer normalizer,
            TenantLifecycleService lifecycle, DurableExecutionRouter durableRouter,
            String defaultAgentId) {
        this.delegate = delegate;
        this.normalizer = normalizer;
        this.lifecycle = lifecycle;
        this.durableRouter = durableRouter;
        this.defaultAgentId = defaultAgentId;
    }

    /** 绑定主 Agent：注册入口由真实网关持有，装饰器不复制注册表。 */
    @Override
    public void bindMainAgent(HarnessAgent agent) {
        delegate.bindMainAgent(agent);
    }

    /** 注册具名 Agent：注册入口由真实网关持有，装饰器不复制注册表。 */
    @Override
    public void registerAgent(String agentId, HarnessAgent agent) {
        delegate.registerAgent(agentId, agent);
    }

    /** 两参执行入口：归一身份后按归属选择统一内核或真实网关。 */
    @Override
    public Mono<Msg> run(MsgContext context, List<Msg> messages) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelRun(n, messages, identity), identity);
        }
        return bind(delegate.run(n.context(), messages, null, n.callerContext()), identity);
    }

    /** 带回包地址的执行入口：统一内核只负责执行，回包仍由渠道自身投递。 */
    @Override
    public Mono<Msg> run(MsgContext context, List<Msg> messages, OutboundAddress outboundAddress) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelRun(n, messages, identity), identity);
        }
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext()), identity);
    }

    /** 带调用方上下文的执行入口：身份归一后的上下文只用于准入与网关富化。 */
    @Override
    public Mono<Msg> run(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelRun(n, messages, identity), identity);
        }
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext()), identity);
    }

    /** 完整入站元数据的执行入口：保留渠道原始消息供网关解析器读取。 */
    @Override
    public Mono<Msg> run(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext,
            InboundMessage inboundMessage) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelRun(n, messages, identity), identity);
        }
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext(),
                inboundMessage), identity);
    }

    /** 单消息执行入口：把消息归一为消息列表后复用同一执行归属判断。 */
    @Override
    public Mono<Msg> run(MsgContext context, Msg message) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelRun(n, List.of(message), identity), identity);
        }
        return bind(delegate.run(n.context(), List.of(message), null, n.callerContext()), identity);
    }

    /** 两参流式入口：归一身份后按归属选择统一内核或真实网关。 */
    @Override
    public Flux<AgentEvent> runStream(MsgContext context, List<Msg> messages) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelStream(n, messages, identity), identity);
        }
        return bind(delegate.runStream(n.context(), messages, null, n.callerContext()), identity);
    }

    /** 带回包地址的流式入口：统一内核只产出事件，回包仍由渠道自身投递。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context, List<Msg> messages, OutboundAddress outboundAddress) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelStream(n, messages, identity), identity);
        }
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext()), identity);
    }

    /** 带调用方上下文的流式入口：身份归一后的上下文只用于准入与网关富化。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelStream(n, messages, identity), identity);
        }
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext()), identity);
    }

    /** 完整入站元数据的流式入口：保留渠道原始消息供网关解析器读取。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext,
            InboundMessage inboundMessage) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        InvocationContext identity = normalizedIdentity(n);
        if (usesKernel(identity)) {
            return bind(kernelStream(n, messages, identity), identity);
        }
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext(),
                inboundMessage), identity);
    }

    /** 子 Agent 调用：由真实网关按暴露句柄路由，装饰器不改变子 Agent 语义。 */
    @Override
    public Mono<Msg> runSubagent(String subagentId, List<Msg> messages) {
        return delegate.runSubagent(subagentId, messages);
    }

    /** 子 Agent 流式调用：由真实网关按暴露句柄路由，装饰器不改变子 Agent 语义。 */
    @Override
    public Flux<AgentEvent> runSubagentStream(String subagentId, List<Msg> messages) {
        return delegate.runSubagentStream(subagentId, messages);
    }

    /** 是否已具备进入统一执行内核的条件：内核已装配且渠道身份归一成功。 */
    private boolean usesKernel(InvocationContext identity) {
        return durableRouter != null && identity != null;
    }

    /** 流式内核入口：把渠道消息翻译为协议无关命令并交给统一执行内核。 */
    private Flux<AgentEvent> kernelStream(
            ChannelIdentityNormalizer.Normalized n, List<Msg> messages, InvocationContext identity) {
        AgentCommand command = kernelCommand(n, messages, identity);
        return durableRouter.execute(command, command.envelope());
    }

    /** 非流式内核入口：取执行流的终态结果作为渠道回复消息。 */
    private Mono<Msg> kernelRun(
            ChannelIdentityNormalizer.Normalized n, List<Msg> messages, InvocationContext identity) {
        AgentCommand command = kernelCommand(n, messages, identity);
        return durableRouter.execute(command, command.envelope())
                .filter(AgentResultEvent.class::isInstance)
                .map(AgentResultEvent.class::cast)
                .map(AgentResultEvent::getResult)
                .last(new AssistantMessage(""));
    }

    /** 构造内核命令：协议特有的回包地址不进入命令，requestId 用于幂等准入。 */
    private AgentCommand kernelCommand(
            ChannelIdentityNormalizer.Normalized n, List<Msg> messages, InvocationContext identity) {
        MsgContext context = n.context();
        String agentId = context != null && context.extra() != null
                ? context.extra().get("agentId") : null;
        if (agentId == null || agentId.isBlank()) {
            agentId = defaultAgentId;
        }
        String sessionId = context == null ? "default" : context.canonicalKey();
        String requestId = UUID.randomUUID().toString();
        return new AgentCommand(
                agentId, sessionId, context == null ? null : context.userId(), sessionId,
                messages == null ? List.of() : messages,
                Map.of(), Map.of(), Map.of(), null, null, null, identity, null,
                new ProtocolEnvelope("im", null, requestId));
    }

    /** 读取归一后的完整身份，并在读取结束后复原调用方身份，避免线程池串租户。 */
    private InvocationContext normalizedIdentity(ChannelIdentityNormalizer.Normalized n) {
        InvocationContext previous = InvocationContext.current();
        try {
            return identityOf(n);
        } finally {
            InvocationContext.attach(previous);
        }
    }

    /** 根据归一结果构造完整身份；未解析出租户时返回空，保持未治理渠道原样透传。 */
    private InvocationContext identityOf(ChannelIdentityNormalizer.Normalized n) {
        String tenant = tenantOf(n);
        if (tenant == null) {
            return null;
        }
        io.yunxi.definition.TenantStatus status = lifecycle.admit(tenant, null);
        return new InvocationContext(tenant, status, n.context().userId(), null,
                "im:" + n.context().channel() + ":" + java.util.UUID.randomUUID(), Map.of());
    }

    /** 从归一后的调用方上下文读取租户标识，缺失时返回空。 */
    private String tenantOf(ChannelIdentityNormalizer.Normalized n) {
        RuntimeContext caller = n.callerContext();
        return caller == null
                ? null
                : (String) caller.get(ChannelIdentityNormalizer.ATTR_IDENTITY_TENANT_ID);
    }

    /** 把完整身份绑定到响应流；身份为空时原样返回，并在绑定前后复原调用方身份。 */
    private <T> Mono<T> bind(Mono<T> source, InvocationContext identity) {
        InvocationContext previous = InvocationContext.current();
        try {
            return identity != null ? InvocationContext.withContext(source, identity) : source;
        } finally {
            InvocationContext.attach(previous);
        }
    }

    /** 把完整身份绑定到事件流；身份为空时原样返回，并在绑定前后复原调用方身份。 */
    private <T> Flux<T> bind(Flux<T> source, InvocationContext identity) {
        InvocationContext previous = InvocationContext.current();
        try {
            return identity != null ? InvocationContext.withContext(source, identity) : source;
        } finally {
            InvocationContext.attach(previous);
        }
    }
}
