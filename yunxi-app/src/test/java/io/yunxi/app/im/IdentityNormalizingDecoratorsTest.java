package io.yunxi.app.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.gateway.Gateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.agentscope.harness.agent.gateway.channel.Channel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;

/**
 * 装饰器链契约：init 拦截注入归一网关、run 入口身份改写、strict 未绑定拒绝
 * （拒绝发生在真实网关调用之前）、未治理消息原样透传。
 */
class IdentityNormalizingDecoratorsTest {

    private static final String TENANT = "t1";
    private static final String CHANNEL = "dingtalk";

    private InMemoryConfigCenterLike configCenter;
    private ChannelIdentityNormalizer strictNormalizer;
    private Gateway realGateway;

    /** InMemoryConfigCenter 的最小替身（同包可见构造，避免拉起 Spring 上下文）。 */
    static final class InMemoryConfigCenterLike extends io.yunxi.config.InMemoryConfigCenter {
    }

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenterLike();
        strictNormalizer = new ChannelIdentityNormalizer(
                configCenter, Map.of(CHANNEL, TENANT), false, null);
        realGateway = mock(Gateway.class);
    }

    private static MsgContext msg(String userId) {
        return new MsgContext(CHANNEL, null, "room-1", null, null, Map.of())
                .withUserId(userId);
    }

    @Test
    void channelDecorator_interceptsInit_andInjectsNormalizingGateway() {
        Channel realChannel = mock(Channel.class);
        when(realChannel.channelId()).thenReturn(CHANNEL);
        IdentityNormalizingChannel decorator = new IdentityNormalizingChannel(
                realChannel, strictNormalizer, new io.yunxi.runtime.tenant.TenantLifecycleService(configCenter),
                null, "agent-1");

        decorator.init(realGateway);

        ArgumentCaptor<Gateway> captor = ArgumentCaptor.forClass(Gateway.class);
        verify(realChannel).init(captor.capture());
        assertEquals(IdentityNormalizingGateway.class, captor.getValue().getClass(),
                "真实渠道持有的 gateway 必须是归一装饰器（覆盖 webhook 自调 dispatch 路径）");
    }

    @Test
    void gatewayDecorator_rewritesUserIdAtRunEntry() {
        configCenter.registerIdentityLink(
                new io.yunxi.definition.IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        io.yunxi.definition.IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));
        IdentityNormalizingGateway gateway = new IdentityNormalizingGateway(realGateway, strictNormalizer, new io.yunxi.runtime.tenant.TenantLifecycleService(configCenter), null, "agent-1");

        gateway.run(msg("wx-1"), List.<Msg>of());

        ArgumentCaptor<MsgContext> captor = ArgumentCaptor.forClass(MsgContext.class);
        verify(realGateway).run(captor.capture(), org.mockito.ArgumentMatchers.<Msg>anyList(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any());
        assertEquals("user-001", captor.getValue().userId(), "进入真实网关前必须完成身份归一");
    }

    @Test
    void gatewayDecorator_strictUnbound_rejectsBeforeReachingRealGateway() {
        IdentityNormalizingGateway gateway = new IdentityNormalizingGateway(realGateway, strictNormalizer, new io.yunxi.runtime.tenant.TenantLifecycleService(configCenter), null, "agent-1");

        assertThrows(IdentityUnboundException.class,
                () -> gateway.run(msg("stranger"), List.<Msg>of()));
        org.mockito.Mockito.verifyNoInteractions(realGateway);
    }

    @Test
    void gatewayDecorator_ungovernedMessage_passesThroughUnchanged() {
        IdentityNormalizingGateway gateway = new IdentityNormalizingGateway(realGateway, strictNormalizer, new io.yunxi.runtime.tenant.TenantLifecycleService(configCenter), null, "agent-1");
        MsgContext webMsg = new MsgContext("chatui", null, "room-1", null, null, Map.of())
                .withUserId("any-user");

        gateway.run(webMsg, List.<Msg>of());

        ArgumentCaptor<MsgContext> captor = ArgumentCaptor.forClass(MsgContext.class);
        verify(realGateway).run(captor.capture(), org.mockito.ArgumentMatchers.<Msg>anyList(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull());
        assertEquals("any-user", captor.getValue().userId());
    }
}
