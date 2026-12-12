package io.yunxi.runtime;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * web 执行门面契约：仅做 Command → MsgContext + Msg 翻译与网关委托；租户越权拦截已收敛到
 * 协议无关 TenantAccessMiddleware，本类不得再持有第二份授权判断。
 */
class DefaultExecutionFacadeTest {

    @Test
    void executeDelegatesToGatewayWithoutOwnAuthorization() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        AgentCommand command = new AgentCommand(
                "a2", null, "u1", "s1", List.of(), Map.of(), null, Map.of(), null, null, null, null, null,
                ProtocolEnvelope.system());

        assertThrows(NoSuchAgentException.class,
                () -> TenantContext.withTenant(facade.execute(command), "t1").blockFirst());
        // 未知 agent 仍由网关注册表解析拒绝（存在性检查），不再由门面做租户分配断言。
        Mockito.verify(gateway).findAgent("a2");
    }

    @Test
    void executeRejectsAgentRemovedFromDefinitionEvenIfGatewayStillHoldsIt() {
        // 框架 HarnessGateway 无 unregister：删除的 Agent 仍留在网关注册表。
        // 执行期必须用定义存在性谓词兜底，防止已删 Agent 经 web/Chat Completions 被调用。
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("deleted")).thenReturn(Mockito.mock(HarnessAgent.class));
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> false);

        AgentCommand command = new AgentCommand(
                "deleted", null, "u1", "s1", List.of(), Map.of(), null, Map.of(), null, null, null, null, null,
                ProtocolEnvelope.system());

        assertThrows(NoSuchAgentException.class,
                () -> TenantContext.withTenant(facade.execute(command), "t1").blockFirst());
        // 谓词先于网关委托：已删 Agent 不应触发真正的推理。
        Mockito.verify(gateway, Mockito.never()).runStream(
                Mockito.any(), Mockito.anyList(), Mockito.any(), Mockito.any());
    }

    @Test
    void executePassesIntentLabelAsCallerContextAttribute() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        ArgumentCaptor<RuntimeContext> callerCaptor = ArgumentCaptor.forClass(RuntimeContext.class);
        Mockito.when(gateway.runStream(
                        Mockito.any(MsgContext.class),
                        Mockito.anyList(),
                        Mockito.any(),
                        callerCaptor.capture()))
                .thenReturn(Flux.empty());
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        AgentCommand command = new AgentCommand(
                "a1", null, "u1", "s1", List.of(), Map.of(), Map.of(), null, null, "翻译", null, null, null,
                ProtocolEnvelope.system());

        TenantContext.withTenant(facade.execute(command), "t1").blockFirst();

        assertEquals("翻译", callerCaptor.getValue().get("yunxi.intent.label"));
    }

    @Test
    void sameUserAndSessionProduceSameGateKeyAcrossProtocols() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        ArgumentCaptor<MsgContext> ctxCaptor = ArgumentCaptor.forClass(MsgContext.class);
        Mockito.when(gateway.runStream(ctxCaptor.capture(), Mockito.anyList(),
                        Mockito.any(), Mockito.any()))
                .thenReturn(Flux.empty());
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        AgentCommand web = new AgentCommand(
                "a1", null, "u1", "s1", List.of(), Map.of(), Map.of(), null, null, null, null, null, null,
                new ProtocolEnvelope("web", null));
        AgentCommand a2a = new AgentCommand(
                "a1", "task-1", "u1", "s1", List.of(), Map.of(), Map.of(), null, null, null, null, null, null,
                new ProtocolEnvelope("a2a", "task-1"));

        TenantContext.withTenant(facade.execute(web), "t1").blockFirst();
        TenantContext.withTenant(facade.execute(a2a, a2a.envelope()), "t1").blockFirst();

        // 跨协议相同 user+session 必须派生同一 threadId → HarnessGateway 的 canonicalKey 与会话闸门串行化生效。
        assertEquals(ctxCaptor.getAllValues().get(0).threadId(), ctxCaptor.getAllValues().get(1).threadId());
    }

    @Test
    void executeOmitsCallerContextWhenIntentAbsent() {
        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent("a1")).thenReturn(Mockito.mock(HarnessAgent.class));
        ArgumentCaptor<RuntimeContext> callerCaptor = ArgumentCaptor.forClass(RuntimeContext.class);
        Mockito.when(gateway.runStream(
                        Mockito.any(MsgContext.class),
                        Mockito.anyList(),
                        Mockito.any(),
                        callerCaptor.capture()))
                .thenReturn(Flux.empty());
        DefaultExecutionFacade facade = new DefaultExecutionFacade(gateway, id -> true);

        AgentCommand command = new AgentCommand(
                "a1", null, "u1", "s1", List.of(), Map.of(), Map.of(), null, null, null, null, null, null,
                ProtocolEnvelope.system());

        TenantContext.withTenant(facade.execute(command), "t1").blockFirst();

        assertNull(
                callerCaptor.getValue(),
                "意图缺失时不构造 callerContext（fail-open：下游选型不受影响）");
    }
}
