package io.yunxi.app.im;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.Gateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import io.agentscope.harness.agent.gateway.channel.OutboundAddress;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Gateway 装饰器：在 {@link Gateway} 入口对 {@link MsgContext} 应用渠道身份归一，
 * 把归一产出的归属租户同时放进调用方 {@link RuntimeContext} 与 Reactor 身份链。
 *
 * <p>之所以包装 Gateway 而非 Channel 的 {@code dispatch}：渠道实现（如钉钉 / 企业微信的 webhook
 * 处理器）在内部以 self-call 调用自己的 dispatch，外部包装的 dispatch 拦截不到 webhook / stream
 * 入站路径；而所有入站路径（含 webhook、stream、编程式调用）都经由渠道持有的 gateway 引用进入
 * {@code run(...) / runStream(...)}，且所有方法签名均以 {@link MsgContext} 为首参——在此单点改写
 * {@code MsgContext.userId} 即可覆盖全部渠道与接收模式。</p>
 *
 * <p>身份传播两条腿：① 归一命中后把归属租户写进 callerContext（框架据此构造 Agent 的
 * {@link RuntimeContext}，供上下文消费方读取）；② 用 {@link TenantContext#withTenant} 把租户绑到
 * 返回的订阅链，使 {@code onAgent} 中间件经 {@code TenantContext.current()} 在异步边界后仍读到
 * 归一租户。未命中归一（未治理 / fallback 未绑定 / 主动播报无 userId）不注入身份，维持原行为。</p>
 *
 * <p>回包寻址 {@link OutboundAddress} 由渠道在归一前已按原始会话构造，不受改写影响。</p>
 */
public final class IdentityNormalizingGateway implements Gateway {

    /** 被包装的真实网关。 */
    private final Gateway delegate;
    /** 渠道身份归一器。 */
    private final ChannelIdentityNormalizer normalizer;
    /** 租户生命周期服务：构造完整身份时取实时 status。 */
    private final TenantLifecycleService lifecycle;

    /** 注入租户生命周期服务，归一命中后构造完整 InvocationContext 下沉订阅链。 */
    public IdentityNormalizingGateway(Gateway delegate, ChannelIdentityNormalizer normalizer,
            TenantLifecycleService lifecycle) {
        this.delegate = delegate;
        this.normalizer = normalizer;
        this.lifecycle = lifecycle;
    }

    /** 绑定主 Agent 直接委托真实网关。 */
    @Override
    public void bindMainAgent(HarnessAgent agent) {
        delegate.bindMainAgent(agent);
    }

    /** 注册 Agent 直接委托真实网关。 */
    @Override
    public void registerAgent(String agentId, HarnessAgent agent) {
        delegate.registerAgent(agentId, agent);
    }

    /** 无回包地址执行：归一身份后委托并把归属租户绑到订阅链。 */
    @Override
    public Mono<Msg> run(MsgContext context, List<Msg> messages) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        return bind(delegate.run(n.context(), messages, null, n.callerContext()), n);
    }

    /** 带回包地址执行：归一身份后委托并把归属租户绑到订阅链。 */
    @Override
    public Mono<Msg> run(MsgContext context, List<Msg> messages, OutboundAddress outboundAddress) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext()), n);
    }

    /** 带调用方上下文执行：归一身份（基于传入 callerContext）后委托并绑定租户。 */
    @Override
    public Mono<Msg> run(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext()), n);
    }

    /** 全参数执行：归一身份后委托并绑定归属租户。 */
    @Override
    public Mono<Msg> run(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext,
            InboundMessage inboundMessage) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        return bind(delegate.run(n.context(), messages, outboundAddress, n.callerContext(),
                inboundMessage), n);
    }

    /** 单消息执行：归一身份后委托并把归属租户绑到订阅链。 */
    @Override
    public Mono<Msg> run(MsgContext context, Msg message) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        return bind(delegate.run(n.context(), List.of(message), null, n.callerContext()), n);
    }

    /** 流式执行（无回包地址）：归一身份后委托并绑定租户。 */
    @Override
    public Flux<AgentEvent> runStream(MsgContext context, List<Msg> messages) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        return bind(delegate.runStream(n.context(), messages, null, n.callerContext()), n);
    }

    /** 流式执行（带回包地址）：归一身份后委托并绑定租户。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context, List<Msg> messages, OutboundAddress outboundAddress) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, null);
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext()),
                n);
    }

    /** 流式执行（带调用方上下文）：归一身份后委托并绑定租户。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext()),
                n);
    }

    /** 全参数流式执行：归一身份后委托并绑定归属租户。 */
    @Override
    public Flux<AgentEvent> runStream(
            MsgContext context,
            List<Msg> messages,
            OutboundAddress outboundAddress,
            RuntimeContext callerContext,
            InboundMessage inboundMessage) {
        ChannelIdentityNormalizer.Normalized n = normalizer.normalize(context, callerContext);
        return bind(delegate.runStream(n.context(), messages, outboundAddress, n.callerContext(),
                inboundMessage), n);
    }

    /**
     * subagent 身份继承：父执行链已通过 {@code InvocationContextAccessor} + Reactor 自动上下文传播
     * 绑定租户，子 agent 的 onAgent 可读取同一身份（见 IdentityNormalizingGatewayTest 的继承契约测试）。
     * 此处不再显式归一或绑定——那是主入站路径的职责，subagent 由框架在父调用链内派生。
     */
    @Override
    public Mono<Msg> runSubagent(String subagentId, List<Msg> messages) {
        return delegate.runSubagent(subagentId, messages);
    }

    /** 子 Agent 流式执行直接委托：身份由父链传播，不在本层归一。 */
    @Override
    public Flux<AgentEvent> runSubagentStream(String subagentId, List<Msg> messages) {
        return delegate.runSubagentStream(subagentId, messages);
    }

    /** 归一命中时取归属租户；未归一（未治理 / fallback / 无 userId）返回 null，不注入身份。 */
    private String tenantOf(ChannelIdentityNormalizer.Normalized n) {
        RuntimeContext caller = n.callerContext();
        return caller == null
                ? null
                : (String) caller.get(ChannelIdentityNormalizer.ATTR_IDENTITY_TENANT_ID);
    }

    /** 构造完整身份：tenant 来自归一映射、user 来自归一后 MsgContext、status 实时判定。 */
    private InvocationContext identityOf(ChannelIdentityNormalizer.Normalized n) {
        String tenant = tenantOf(n);
        if (tenant == null) {
            return null;
        }
        io.yunxi.definition.TenantStatus status = lifecycle.admit(tenant, null);
        return new InvocationContext(tenant, status, n.context().userId(), null,
                "im:" + n.context().channel() + ":" + java.util.UUID.randomUUID(), Map.of());
    }

    /** 归一命中时把完整身份绑定到 Mono 订阅链，否则原样返回；admit 的 ThreadLocal 副作用同步复原。 */
    private <T> Mono<T> bind(Mono<T> source, ChannelIdentityNormalizer.Normalized n) {
        InvocationContext previous = InvocationContext.current();
        try {
            InvocationContext identity = identityOf(n);
            return identity != null ? InvocationContext.withContext(source, identity) : source;
        } finally {
            InvocationContext.attach(previous);
        }
    }

    /** 归一命中时把完整身份绑定到 Flux 订阅链，否则原样返回；admit 的 ThreadLocal 副作用同步复原。 */
    private <T> Flux<T> bind(Flux<T> source, ChannelIdentityNormalizer.Normalized n) {
        InvocationContext previous = InvocationContext.current();
        try {
            InvocationContext identity = identityOf(n);
            return identity != null ? InvocationContext.withContext(source, identity) : source;
        } finally {
            InvocationContext.attach(previous);
        }
    }
}
