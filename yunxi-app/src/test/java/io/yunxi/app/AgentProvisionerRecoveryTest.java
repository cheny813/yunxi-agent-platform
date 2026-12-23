package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agui.registry.AguiAgentRegistry;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.spring.boot.admin.registry.AgentRegistry;
import io.yunxi.app.shard.AgentShardResolver;
import io.yunxi.app.startup.StartupGate;
import io.yunxi.capability.McpDirectory;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.AgentConfigurer;
import io.yunxi.runtime.AgentDefinitionLoader;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

/**
 * MCP 构建期失败 → 实例换装自愈的聚焦单测：
 * 构建（布建）期 MCP 服务器不可达时登记待换装；共享连接恢复可达后触发 Agent 实例换装，
 * 新实例（含重新派生的工具集与权限上下文）替换四处注册真相源，并清空待换装登记。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AgentProvisionerRecoveryTest {

    private final AgentDefinitionLoader loader = mock(AgentDefinitionLoader.class);
    private final AgentConfigurer configurer = mock(AgentConfigurer.class);
    private final AguiAgentRegistry agui = mock(AguiAgentRegistry.class);
    private final A2aServerRegistry a2a = mock(A2aServerRegistry.class);
    private final HarnessGateway gateway = mock(HarnessGateway.class);
    private final McpDirectory mcpDirectory = mock(McpDirectory.class);
    private final StartupGate startupGate = mock(StartupGate.class);
    private final AgentShardResolver shardResolver = mock(AgentShardResolver.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<AgentRegistry> adminRegistry = mock(ObjectProvider.class);

    private final HarnessAgent agentA = mock(HarnessAgent.class);
    private final HarnessAgent agentA2 = mock(HarnessAgent.class);

    private AgentProvisioner provisioner() {
        when(agentA.getName()).thenReturn("A");
        when(agentA2.getName()).thenReturn("A2");
        when(startupGate.tryAcquire()).thenReturn(true);
        when(loader.loadAllSpecs()).thenReturn(List.of(spec()));
        when(shardResolver.owns("a")).thenReturn(true);
        when(configurer.configureDetailed(any()))
                .thenReturn(new AgentConfigurer.ProvisionedAgent(agentA, List.of("mcp1")))
                .thenReturn(new AgentConfigurer.ProvisionedAgent(agentA2, List.of()));
        return new AgentProvisioner(loader, configurer, agui, a2a, gateway,
                mock(io.yunxi.runtime.AgentExecutor.class), new A2aIdentityResolver(),
                new A2aExecutorProvider(), List.of(),
                adminRegistry, startupGate, shardResolver, mcpDirectory,
                "localhost", 8080, "/a2a", mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(io.yunxi.app.mcp.MemoryCapabilityInvalidation.class));
    }

    private static AgentSpec spec() {
        return new AgentSpec(
                new AgentSpec.Identity("a", "A", "test"),
                null, null, null, null, null, new AgentSpec.SubagentsConfig(List.of()), null);
    }

    @Test
    void provisionThenProbeRebuildSwapsAgentAcrossRegistries() {
        AgentProvisioner p = provisioner();

        // 布建：构建期 mcp1 不可达，登记待换装
        p.provision();
        verify(gateway).registerAgent("a", agentA);
        verify(gateway).bindMainAgent(agentA);

        // 探活：mcp1 不可达 → 不换装
        when(mcpDirectory.probe("mcp1")).thenReturn(false);
        p.probeAndRebuild();
        verify(gateway, times(1)).registerAgent(any(), any());

        // 探活：mcp1 恢复 → 换装，新实例替换四处真相源，主 Agent 重新绑定
        // fail-open 也走 ConfigCenter 最新 spec（统一真相源），需 stub loadSpec。
        when(loader.loadSpec("a")).thenReturn(java.util.Optional.of(spec()));
        when(shardResolver.owns("a")).thenReturn(true);
        when(mcpDirectory.probe("mcp1")).thenReturn(true);
        p.probeAndRebuild();
        verify(gateway).registerAgent("a", agentA2);
        verify(gateway).bindMainAgent(agentA2);
        verify(a2a).evict("a");

        // 恢复完成：待换装清空，再次探活不重复重建
        p.probeAndRebuild();
        verify(configurer, times(2)).configureDetailed(any());
    }

    @Test
    void reprovisionSingleAgentOnlyRebuildsTarget() {
        // 独立桩：只精确重建 "a"，不先全量 provision，避免 configureDetailed 序列桩被消费。
        when(loader.loadSpec("a")).thenReturn(java.util.Optional.of(spec()));
        when(shardResolver.owns("a")).thenReturn(true);
        when(configurer.configureDetailed(any()))
                .thenReturn(new AgentConfigurer.ProvisionedAgent(agentA, List.of()));
        AgentProvisioner p = new AgentProvisioner(loader, configurer, agui, a2a, gateway,
                mock(io.yunxi.runtime.AgentExecutor.class), new A2aIdentityResolver(),
                new A2aExecutorProvider(), List.of(),
                adminRegistry, startupGate, shardResolver, mcpDirectory,
                "localhost", 8080, "/a2a", mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(io.yunxi.app.mcp.MemoryCapabilityInvalidation.class));

        p.reprovisionSingleAgent("a");

        // 只构建目标 1 次；b 从未被查询/构建/注册。
        verify(configurer, times(1)).configureDetailed(any());
        verify(gateway).registerAgent(org.mockito.ArgumentMatchers.eq("a"),
                org.mockito.ArgumentMatchers.any());
        verify(gateway, org.mockito.Mockito.never()).registerAgent(
                org.mockito.ArgumentMatchers.eq("b"), org.mockito.ArgumentMatchers.any());
        verify(loader, org.mockito.Mockito.never()).loadAllSpecs();
    }

    @Test
    void onAgentCapabilityChangedRebuildsTargetAgent() {
        when(loader.loadSpec("a")).thenReturn(java.util.Optional.of(spec()));
        when(shardResolver.owns("a")).thenReturn(true);
        when(configurer.configureDetailed(any()))
                .thenReturn(new AgentConfigurer.ProvisionedAgent(agentA, List.of()));
        AgentProvisioner p = new AgentProvisioner(loader, configurer, agui, a2a, gateway,
                mock(io.yunxi.runtime.AgentExecutor.class), new A2aIdentityResolver(),
                new A2aExecutorProvider(), List.of(),
                adminRegistry, startupGate, shardResolver, mcpDirectory,
                "localhost", 8080, "/a2a", mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(io.yunxi.app.mcp.MemoryCapabilityInvalidation.class));

        p.onAgentCapabilityChanged(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_CAPABILITY_CHANGED,
                java.util.Map.of("agentId", "a"), null));

        verify(configurer, times(1)).configureDetailed(any());
        verify(gateway).registerAgent("a", agentA);
    }

    @Test
    void reprovisionSingleAgentNoopForUnknownOrForeignAgent() {
        AgentProvisioner p = provisioner();
        when(loader.loadSpec("unknown")).thenReturn(java.util.Optional.empty());
        p.reprovisionSingleAgent("unknown");
        verify(configurer, org.mockito.Mockito.never()).configureDetailed(any());

        // 非本实例分片：加载到了 spec 也不构建。
        when(loader.loadSpec("foreign")).thenReturn(java.util.Optional.of(spec()));
        when(shardResolver.owns("foreign")).thenReturn(false);
        p.reprovisionSingleAgent("foreign");
        verify(configurer, org.mockito.Mockito.never()).configureDetailed(any());
    }

    @Test
    void onAgentRemovedDeregistersOnlyTargetAgent() {
        AgentRegistry admin = mock(AgentRegistry.class);
        // ObjectProvider#ifAvailable(Consumer) 在 mock 上默认不执行 consumer，需显式触发。
        org.mockito.Mockito.doAnswer(inv -> {
            ((java.util.function.Consumer<AgentRegistry>) inv.getArgument(0)).accept(admin);
            return null;
        }).when(adminRegistry).ifAvailable(any(java.util.function.Consumer.class));
        when(shardResolver.owns("b")).thenReturn(true);
        AgentProvisioner p = new AgentProvisioner(loader, configurer, agui, a2a, gateway,
                mock(io.yunxi.runtime.AgentExecutor.class), new A2aIdentityResolver(),
                new A2aExecutorProvider(), List.of(),
                adminRegistry, startupGate, shardResolver, mcpDirectory,
                "localhost", 8080, "/a2a", mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(io.yunxi.app.mcp.MemoryCapabilityInvalidation.class));

        p.onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED,
                java.util.Map.of("agentId", "b"), null));

        // 可撤销的三处注册表定点注销 b
        verify(agui).unregister("b");
        verify(a2a).evict("b");
        verify(admin).unregister("b");
        // 定点：其它 agent 不受影响（不触发全量重建）
        verify(configurer, org.mockito.Mockito.never()).configureDetailed(any());
        verify(loader, org.mockito.Mockito.never()).loadAllSpecs();
        verify(gateway, org.mockito.Mockito.never()).registerAgent(any(), any());
    }

    @Test
    void onAgentRemovedIgnoresNonTargetTypeAndMissingAgentId() {
        AgentProvisioner p = provisioner();
        // 类型不符：忽略
        p.onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.MCP_RECOVERED,
                java.util.Map.of("agentId", "b"), null));
        // 缺 agentId：忽略
        p.onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED,
                java.util.Map.of(), null));
        verify(agui, org.mockito.Mockito.never()).unregister(any());
        verify(a2a, org.mockito.Mockito.never()).evict(any());
    }

    @Test
    void onAgentRemovedSkipsForeignShard() {
        AgentProvisioner p = provisioner();
        when(shardResolver.owns("foreign")).thenReturn(false);

        p.onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED,
                java.util.Map.of("agentId", "foreign"), null));

        verify(agui, never()).unregister("foreign");
        verify(a2a, never()).evict("foreign");
    }

    @Test
    void onAgentRemovedClearsMainAgentBinding() throws Exception {
        AgentProvisioner p = provisioner();
        p.provision();

        p.onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED,
                java.util.Map.of("agentId", "a"), null));

        java.lang.reflect.Field field = AgentProvisioner.class.getDeclaredField("mainAgentId");
        field.setAccessible(true);
        assertEquals(null, field.get(p));
        verify(gateway, times(1)).bindMainAgent(agentA);
        verify(gateway, never()).bindMainAgent(null);
    }

    @Test
    void probeDoesNotRebuildWhenProbeStillFails() {
        AgentProvisioner p = provisioner();

        p.provision();
        when(mcpDirectory.probe("mcp1")).thenReturn(false);
        p.probeAndRebuild();

        // 目标仍不可达：不得换装（保留待换装登记，下轮再探）
        verify(configurer, times(1)).configureDetailed(any());
        verify(gateway, times(1)).registerAgent(any(), any());
    }

    @Test
    void removalDuringProvisionSerializesAfterRegistration() throws Exception {
        CountDownLatch buildStarted = new CountDownLatch(1);
        CountDownLatch releaseBuild = new CountDownLatch(1);
        when(startupGate.tryAcquire()).thenReturn(true);
        when(loader.loadAllSpecs()).thenReturn(List.of(spec()));
        when(shardResolver.owns("a")).thenReturn(true);
        when(configurer.configureDetailed(any())).thenAnswer(inv -> {
            buildStarted.countDown();
            releaseBuild.await(5, TimeUnit.SECONDS);
            return new AgentConfigurer.ProvisionedAgent(agentA, List.of());
        });
        AgentProvisioner p = new AgentProvisioner(loader, configurer, agui, a2a, gateway,
                mock(io.yunxi.runtime.AgentExecutor.class), new A2aIdentityResolver(),
                new A2aExecutorProvider(), List.of(),
                adminRegistry, startupGate, shardResolver, mcpDirectory,
                "localhost", 8080, "/a2a", mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(io.yunxi.app.mcp.MemoryCapabilityInvalidation.class));

        CompletableFuture<Void> provisioning = CompletableFuture.runAsync(p::provision);
        try {
            assertTrue(buildStarted.await(5, TimeUnit.SECONDS), "布建应进入 configureDetailed");
            CompletableFuture<Void> removal = CompletableFuture.runAsync(() -> p.onAgentRemoved(
                    io.yunxi.fabric.CrossInstanceEvent.of(
                            io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED,
                            java.util.Map.of("agentId", "a"), null)));
            assertThrows(TimeoutException.class, () -> removal.get(200, TimeUnit.MILLISECONDS),
                    "删除事件须等待布建持有同一 monitor，不得交错注册");
            releaseBuild.countDown();
            provisioning.get(5, TimeUnit.SECONDS);
            removal.get(5, TimeUnit.SECONDS);
        } finally {
            releaseBuild.countDown();
        }

        InOrder order = inOrder(agui);
        order.verify(agui).registerFactory(org.mockito.ArgumentMatchers.eq("a"), any());
        order.verify(agui).unregister("a");
        verify(a2a).evict("a");
    }
}
