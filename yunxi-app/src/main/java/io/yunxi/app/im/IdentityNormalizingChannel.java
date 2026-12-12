package io.yunxi.app.im;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.gateway.Gateway;
import io.agentscope.harness.agent.gateway.channel.Channel;
import io.agentscope.harness.agent.gateway.channel.ChannelConfig;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import io.agentscope.harness.agent.gateway.channel.OutboundAddress;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Channel 装饰器：拦截 {@link #init(Gateway)}，把渠道内部持有的 gateway 引用替换为
 * {@link IdentityNormalizingGateway}（渠道身份归一入口），其余方法全部委托真实渠道。
 *
 * <p>只包装受治理渠道（装配期由 {@code ChannelIdentityNormalizer#governs} 判定），
 * 未治理渠道不包装、零行为变化。会话路由与回包寻址不受影响：装饰器不改
 * {@link ChannelConfig} 与 {@link InboundMessage}，仅在消息真正进入网关时改写身份。</p>
 */
public final class IdentityNormalizingChannel implements Channel {

    /** 被包装的真实渠道。 */
    private final Channel delegate;
    /** 渠道身份归一器。 */
    private final ChannelIdentityNormalizer normalizer;
    /** 租户生命周期服务：供 Gateway 构造完整身份取实时 status。 */
    private final TenantLifecycleService lifecycle;
    private final io.yunxi.app.DurableExecutionRouter durableRouter;
    private final String defaultAgentId;

    public IdentityNormalizingChannel(Channel delegate, ChannelIdentityNormalizer normalizer,
            TenantLifecycleService lifecycle, io.yunxi.app.DurableExecutionRouter durableRouter,
            String defaultAgentId) {
        this.delegate = delegate;
        this.normalizer = normalizer;
        this.lifecycle = lifecycle;
        this.durableRouter = durableRouter;
        this.defaultAgentId = defaultAgentId;
    }

    /** 返回真实渠道 ID。 */
    @Override
    public String channelId() {
        return delegate.channelId();
    }

    /** 返回真实渠道配置（不受归一影响）。 */
    @Override
    public ChannelConfig config() {
        return delegate.config();
    }

    /** 拦截网关注入：真实渠道此后收到的所有 run / runStream 调用均先经身份归一。 */
    @Override
    public void init(Gateway gateway) {
        delegate.init(new IdentityNormalizingGateway(
                gateway, normalizer, lifecycle, durableRouter, defaultAgentId));
    }

    /** 启动真实渠道。 */
    @Override
    public void start() {
        delegate.start();
    }

    /** 停止真实渠道。 */
    @Override
    public void stop() {
        delegate.stop();
    }

    /** 单条入站消息分发直接委托真实渠道。 */
    @Override
    public Mono<Msg> dispatch(InboundMessage message) {
        return delegate.dispatch(message);
    }

    /** 流式入站消息分发直接委托真实渠道。 */
    @Override
    public Flux<AgentEvent> dispatchStream(InboundMessage message) {
        return delegate.dispatchStream(message);
    }

    /** 回包投递直接委托真实渠道。 */
    @Override
    public void deliver(OutboundAddress address, List<Msg> messages) {
        delegate.deliver(address, messages);
    }

    /** 带回执的回包投递直接委托真实渠道。 */
    @Override
    public Mono<String> deliverWithReceipt(OutboundAddress address, Msg message,
            String deliveryId) {
        return delegate.deliverWithReceipt(address, message, deliveryId);
    }

    /** 路由配置更新直接委托真实渠道。 */
    @Override
    public boolean applyRoutingConfig(ChannelConfig newConfig) {
        return delegate.applyRoutingConfig(newConfig);
    }
}
