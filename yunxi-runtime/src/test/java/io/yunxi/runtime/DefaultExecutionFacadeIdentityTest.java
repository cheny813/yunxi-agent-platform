package io.yunxi.runtime;

import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 统一执行内核的身份绑定契约：命令携带的完整身份由内核写入订阅链，
 * 入口不再各自绑定 TenantContext， Middleware 在同一条链上读到同一份身份。
 */
class DefaultExecutionFacadeIdentityTest {

    /** 身份断言读的是 InvocationContext 的 ThreadLocal；测试结束后清理，防止池化线程串身份。 */
    @AfterEach
    void tearDown() {
        InvocationContext.clear();
    }

    @Test
    void executeBindsCommandIdentityToSubscriptionChain() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        AtomicReference<InvocationContext> seen = new AtomicReference<>();
        Mockito.when(gateway.runStream(
                        Mockito.any(MsgContext.class), Mockito.anyList(), Mockito.any(), Mockito.any()))
                .thenAnswer(inv -> Flux.defer(() -> {
                    seen.set(InvocationContext.current());
                    return Flux.empty();
                }));
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        InvocationContext identity = new InvocationContext(
                "tenant-x", TenantStatus.ACTIVE, "user-1", "app-1", "trace-1", Map.of());
        AgentCommand command = new AgentCommand(
                "a1", null, "user-1", "s1", List.of(), Map.of(), Map.of(), Map.of(),
                null, null, null, identity, null, ProtocolEnvelope.system());

        facade.execute(command).blockFirst();

        assertEquals("tenant-x", seen.get().tenantId());
        assertEquals("app-1", seen.get().appId());
        assertEquals("user-1", seen.get().userId());
        assertEquals("trace-1", seen.get().traceId());
    }

    @Test
    void executeKeepsMiddlewareTenantReadableFromCommandIdentity() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        AtomicReference<String> seenTenant = new AtomicReference<>();
        Mockito.when(gateway.runStream(
                        Mockito.any(MsgContext.class), Mockito.anyList(), Mockito.any(), Mockito.any()))
                .thenAnswer(inv -> Flux.defer(() -> {
                    seenTenant.set(TenantContext.current());
                    return Flux.empty();
                }));
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        InvocationContext identity = new InvocationContext(
                "tenant-y", TenantStatus.SUSPENDED, "user-2", "app-2", null, Map.of());
        AgentCommand command = new AgentCommand(
                "a1", null, "user-2", "s1", List.of(), Map.of(), Map.of(), Map.of(),
                null, null, null, identity, null, ProtocolEnvelope.system());

        facade.execute(command).blockFirst();

        // 状态随身份一起传播，Middleware 在异步边界后仍读到入站值而非回退 ACTIVE。
        assertEquals("tenant-y", seenTenant.get());
        assertEquals(TenantStatus.SUSPENDED, identity.tenantStatus());
    }

    @Test
    void executePassesThroughWhenCommandIdentityAbsent() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        InvocationContext.clear();
        AtomicReference<InvocationContext> seen = new AtomicReference<>();
        Mockito.when(gateway.runStream(
                        Mockito.any(MsgContext.class), Mockito.anyList(), Mockito.any(), Mockito.any()))
                .thenAnswer(inv -> Flux.defer(() -> {
                    seen.set(InvocationContext.current());
                    return Flux.empty();
                }));
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        AgentCommand command = new AgentCommand(
                "a1", null, "user-3", "s1", List.of(), Map.of(), Map.of(), Map.of(),
                null, null, null, null, null, ProtocolEnvelope.system());

        facade.execute(command).blockFirst();

        // 多租户关闭 / 未治理渠道：无身份时透传不绑定，Middleware fail-open（与旧语义一致）。
        assertNull(seen.get());
    }
}
