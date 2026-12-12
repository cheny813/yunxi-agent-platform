package io.yunxi.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.gateway.Gateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import io.yunxi.app.DurableExecutionRouter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 归一网关的完整身份传播契约：归一命中后把归属租户随完整身份绑到订阅链，跨线程可读、终止后清理。 */
class IdentityNormalizingGatewayTest {

    private static final String TENANT = "t1";
    private static final String CHANNEL = "dingtalk";

    private InMemoryConfigCenter configCenter;
    private Gateway delegate;
    private ChannelIdentityNormalizer normalizer;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        configCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));
        delegate = mock(Gateway.class);
        normalizer = new ChannelIdentityNormalizer(configCenter, Map.of(CHANNEL, TENANT), false, null);
        InvocationContext.clear();
    }

    @AfterEach
    void tearDown() {
        InvocationContext.clear();
    }

    @SuppressWarnings("unchecked")
    private IdentityNormalizingGateway gateway() {
        return new IdentityNormalizingGateway(delegate, normalizer,
                new TenantLifecycleService(configCenter), null, "agent-1");
    }

    private static MsgContext context() {
        return new MsgContext(CHANNEL, null, "room-1", null, null, Map.of()).withUserId("wx-1");
    }

    @Test
    void runStream_carriesFullIdentityAcrossSchedulerBoundary() {
        AtomicReference<String> seenTenant = new AtomicReference<>();
        AtomicReference<String> seenUser = new AtomicReference<>();
        when(delegate.runStream(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    RuntimeContext caller = inv.getArgument(3);
                    assertEquals(TENANT, caller.get(ChannelIdentityNormalizer.ATTR_IDENTITY_TENANT_ID),
                            "归一富化后的 callerContext 必须透传给 delegate");
                    return Flux.just(mock(AgentEvent.class))
                            .publishOn(Schedulers.boundedElastic())
                            .doOnNext(e -> {
                                InvocationContext current = InvocationContext.current();
                                seenTenant.set(current == null ? null : current.tenantId());
                                seenUser.set(current == null ? null : current.userId());
                            });
                });

        Flux<AgentEvent> out = gateway().runStream(
                context(), List.of(mock(Msg.class)), null, RuntimeContext.builder().build(),
                mock(InboundMessage.class));
        assertEquals(1, out.collectList().block().size());

        assertEquals(TENANT, seenTenant.get(), "租户身份须随订阅链跨线程传播，供中间件读取");
        assertEquals("user-001", seenUser.get(), "完整身份须含归一后的统一用户标识");
    }

    @Test
    void runStream_withoutCallerContext_stillNormalizesAndCarriesTenant() {
        AtomicReference<String> seen = new AtomicReference<>();
        when(delegate.runStream(any(), any(), any(), any()))
                .thenReturn(Flux.just(mock(AgentEvent.class))
                        .publishOn(Schedulers.boundedElastic())
                        .doOnNext(e -> {
                            InvocationContext current = InvocationContext.current();
                            seen.set(current == null ? null : current.tenantId());
                        }));

        Flux<AgentEvent> out = gateway().runStream(
                context(), List.of(mock(Msg.class)), null, null);
        out.collectList().block();

        assertEquals(TENANT, seen.get(), "无 callerContext 时仍须归一身份并传播");
    }

    @Test
    void run_carriesFullIdentityThroughMono() {
        AtomicReference<String> seen = new AtomicReference<>();
        when(delegate.run(any(), any(), any(), any()))
                .thenReturn(Mono.fromCallable(() -> mock(Msg.class))
                        .publishOn(Schedulers.boundedElastic())
                        .doOnNext(e -> {
                            InvocationContext current = InvocationContext.current();
                            seen.set(current == null ? null : current.tenantId());
                        }));

        gateway().run(context(), List.of(mock(Msg.class)), null, RuntimeContext.builder().build()).block();

        assertEquals(TENANT, seen.get(), "Mono 路径也须传播完整身份");
    }

    @Test
    void suspendedTenantRejectionRestoresCallerIdentity() {
        InMemoryConfigCenter suspendedCenter = new InMemoryConfigCenter();
        suspendedCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));
        suspendedCenter.registerTenant(io.yunxi.definition.Tenant.active(TENANT, "t").withStatus(
                io.yunxi.definition.TenantStatus.SUSPENDED));
        ChannelIdentityNormalizer n = new ChannelIdentityNormalizer(
                suspendedCenter, Map.of(CHANNEL, TENANT), false, null);
        Gateway d = mock(Gateway.class);
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(d, n,
                new TenantLifecycleService(suspendedCenter), null, "agent-1");

        io.yunxi.runtime.tenant.InvocationContext caller =
                new io.yunxi.runtime.tenant.InvocationContext("caller", null, "cu", null, null, Map.of());
        io.yunxi.runtime.tenant.InvocationContext.attach(caller);
        try {
            org.junit.jupiter.api.Assertions.assertThrows(
                    io.yunxi.runtime.tenant.TenantNotServiceableException.class,
                    () -> gw.run(context(), List.of(mock(Msg.class)), null, RuntimeContext.builder().build()));
            io.yunxi.runtime.tenant.InvocationContext current =
                    io.yunxi.runtime.tenant.InvocationContext.current();
            assertEquals("caller", current == null ? null : current.tenantId(),
                    "SUSPENDED 拒绝后须复原调用方身份，避免线程池串租户");
        } finally {
            io.yunxi.runtime.tenant.InvocationContext.clear();
        }
    }

    @Test
    void runStream_ungovernedChannel_doesNotInjectIdentity() {
        AtomicReference<String> seen = new AtomicReference<>();
        ChannelIdentityNormalizer fallback = new ChannelIdentityNormalizer(
                new InMemoryConfigCenter(), Map.of(CHANNEL, TENANT), true, null);
        Gateway localDelegate = mock(Gateway.class);
        when(localDelegate.runStream(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> Flux.just(mock(AgentEvent.class))
                        .publishOn(Schedulers.boundedElastic()));

        AtomicReference<String> unused = new AtomicReference<>();
        Flux<AgentEvent> out = new IdentityNormalizingGateway(localDelegate, fallback,
                new TenantLifecycleService(new InMemoryConfigCenter()), null, "agent-1")
                .runStream(context(), List.of(mock(Msg.class)), null, null, mock(InboundMessage.class));
        out.doOnNext(e -> unused.set(TenantContext.current())).collectList().block();

        assertNull(unused.get(), "未绑定身份不得注入租户身份");
        verify(localDelegate).runStream(any(), any(), any(), eq(null), any());
    }

    @Test
    void runStream_switchedTenant_usesUnifiedKernelOnly() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(true);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        List<AgentEvent> events = gw.runStream(
                context(), List.of(mock(Msg.class)), null, RuntimeContext.builder().build())
                .collectList().block();

        assertThat(events).isNotNull();
        assertThat(events).anyMatch(AgentResultEvent.class::isInstance);
        org.mockito.ArgumentCaptor<AgentCommand> command =
                org.mockito.ArgumentCaptor.forClass(AgentCommand.class);
        verify(router).execute(command.capture(), any(ProtocolEnvelope.class));
        assertThat(command.getValue().agentId()).isEqualTo("agent-1");
        assertThat(command.getValue().invocation().tenantId()).isEqualTo(TENANT);
        verify(delegate, never()).runStream(any(), any(), any(), any(), any());
    }

    @Test
    void runStream_unswitchedTenantUsesUnifiedKernelOnly() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(false);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));
        when(delegate.runStream(any(), any(), any(), any(), any())).thenReturn(Flux.empty());
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        List<AgentEvent> events = gw.runStream(
                context(), List.of(mock(Msg.class)), null, RuntimeContext.builder().build(),
                mock(InboundMessage.class))
                .collectList().block();

        assertThat(events).anyMatch(AgentResultEvent.class::isInstance);
        org.mockito.ArgumentCaptor<AgentCommand> command =
                org.mockito.ArgumentCaptor.forClass(AgentCommand.class);
        verify(router).execute(command.capture(), any(ProtocolEnvelope.class));
        assertThat(command.getValue().invocation().tenantId()).isEqualTo(TENANT);
        verify(delegate, never()).runStream(any(), any(), any(), any(), any());
    }

    @Test
    void run_unswitchedTenantReturnsKernelResultMessage() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(false);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));
        when(delegate.run(any(), any(), any(), any())).thenReturn(Mono.empty());
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        Msg result = gw.run(context(), List.of(mock(Msg.class)), null,
                RuntimeContext.builder().build()).block();

        assertThat(result).isNotNull();
        assertThat(result.getTextContent()).isEqualTo("kernel-ok");
        verify(router).execute(any(AgentCommand.class), any(ProtocolEnvelope.class));
        verify(delegate, never()).run(any(), any(), any(), any());
    }

    @Test
    void everyGovernedOverloadUsesKernelAndCarriesNoImTaskId() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");
        List<Msg> messages = List.of(mock(Msg.class));
        RuntimeContext caller = RuntimeContext.builder().build();
        InboundMessage inbound = mock(InboundMessage.class);

        gw.run(context(), messages).block();
        gw.run(context(), messages, null).block();
        gw.run(context(), messages, null, caller).block();
        gw.run(context(), messages, null, caller, inbound).block();
        gw.run(context(), mock(Msg.class)).block();
        gw.runStream(context(), messages).collectList().block();
        gw.runStream(context(), messages, null).collectList().block();
        gw.runStream(context(), messages, null, caller).collectList().block();
        gw.runStream(context(), messages, null, caller, inbound).collectList().block();

        org.mockito.ArgumentCaptor<AgentCommand> command =
                org.mockito.ArgumentCaptor.forClass(AgentCommand.class);
        verify(router, org.mockito.Mockito.times(9)).execute(command.capture(),
                any(ProtocolEnvelope.class));
        assertThat(command.getAllValues()).allSatisfy(captured -> {
            assertThat(captured.envelope().taskId()).isNull();
            assertThat(captured.envelope().requestId()).isNotBlank();
        });
        org.mockito.Mockito.verifyNoInteractions(delegate);
        org.mockito.Mockito.verify(router, org.mockito.Mockito.never()).isDurable(any());
    }

    @Test
    void runReturnsTerminalKernelResultWhenMultipleResultsEmitted() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenReturn(Flux.just(
                        new AgentResultEvent(new AssistantMessage("intermediate")),
                        new AgentResultEvent(new AssistantMessage("final"))));
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        Msg result = gw.run(context(), List.of(mock(Msg.class)), null,
                RuntimeContext.builder().build()).block();

        assertThat(result).isNotNull();
        assertThat(result.getTextContent()).isEqualTo("final");
    }

    @Test
    void runStream_ungovernedChannelWithRouterStillDelegates() {
        ChannelIdentityNormalizer fallback = new ChannelIdentityNormalizer(
                new InMemoryConfigCenter(), Map.of(CHANNEL, TENANT), true, null);
        Gateway localDelegate = mock(Gateway.class);
        when(localDelegate.runStream(any(), any(), any(), any(), any()))
                .thenReturn(Flux.empty());
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(localDelegate, fallback,
                new TenantLifecycleService(new InMemoryConfigCenter()), router, "agent-1");

        gw.runStream(context(), List.of(mock(Msg.class)), null, null, mock(InboundMessage.class))
                .collectList().block();

        verify(localDelegate).runStream(any(), any(), any(), org.mockito.ArgumentMatchers.isNull(),
                any());
        org.mockito.Mockito.verifyNoInteractions(router);
    }

    @Test
    void run_switchedTenantReturnsKernelResultMessage() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(true);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenAnswer(invocation -> Flux.<AgentEvent>just(
                        new AgentResultEvent(new AssistantMessage("kernel-ok"))));
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        Msg result = gw.run(context(), List.of(mock(Msg.class)), null,
                RuntimeContext.builder().build()).block();

        assertThat(result).isNotNull();
        assertThat(result.getTextContent()).isEqualTo("kernel-ok");
        verify(delegate, never()).run(any(), any(), any(), any());
    }

    @Test
    void run_switchedTenantWithoutResultEventReturnsEmptyMessage() {
        DurableExecutionRouter router = mock(DurableExecutionRouter.class);
        when(router.isDurable(any())).thenReturn(true);
        when(router.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenReturn(Flux.just(mock(AgentEvent.class)));
        IdentityNormalizingGateway gw = new IdentityNormalizingGateway(
                delegate, normalizer, new TenantLifecycleService(configCenter), router, "agent-1");

        Msg result = gw.run(context(), List.of(mock(Msg.class)), null,
                RuntimeContext.builder().build()).block();

        assertThat(result).isNotNull();
        assertThat(result.getTextContent()).isEmpty();
    }

}
