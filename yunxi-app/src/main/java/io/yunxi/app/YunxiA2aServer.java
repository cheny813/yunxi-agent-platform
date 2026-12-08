package io.yunxi.app;

import io.a2a.server.events.InMemoryQueueManager;
import io.a2a.server.requesthandlers.DefaultRequestHandler;
import io.a2a.server.tasks.BasePushNotificationSender;
import io.a2a.server.tasks.InMemoryPushNotificationConfigStore;
import io.a2a.server.tasks.InMemoryTaskStore;
import io.a2a.spec.AgentCard;
import io.a2a.spec.TransportProtocol;
import io.a2a.transport.jsonrpc.handler.JSONRPCHandler;
import io.agentscope.core.a2a.server.card.AgentScopeAgentCardConverter;
import io.agentscope.core.a2a.server.card.ConfigurableAgentCard;
import io.agentscope.core.a2a.server.executor.AgentExecuteProperties;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.agentscope.core.a2a.server.registry.AgentRegistryService;
import io.agentscope.core.a2a.server.transport.TransportProperties;
import io.agentscope.core.a2a.server.transport.jsonrpc.JsonRpcTransportWrapper;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * yunxi 自行组装的 A2A server：与框架 {@code AgentScopeA2aServer} 对外形态一致，
 * 但注入 {@link IdentityAwareA2aExecutor}——框架 builder 内部硬编码的 executor 不喂给
 * 真正执行 Agent 的 DefaultRequestHandler，身份无法进入执行线程。
 *
 * <p>全部使用 SDK / 框架 public 组件（javap 验证 0.3.3.Final / 2.1.0-BETA1），
 * Task/EventQueue/流式映射语义仍由框架 AgentScopeAgentExecutor 原样承担。</p>
 */
final class YunxiA2aServer {

    private final AgentCard agentCard;
    private final JsonRpcTransportWrapper transportWrapper;
    private final AgentRegistryService agentRegistry;
    private final Set<TransportProperties> transportProperties;

    YunxiA2aServer(AgentRunner agentRunner, ConfigurableAgentCard configurableCard,
            TransportProperties transport, A2aIdentityResolver identityResolver,
            Executor executor,
            List<io.agentscope.core.a2a.server.registry.AgentRegistry> registries) {
        AgentExecuteProperties properties = AgentExecuteProperties.builder().build();
        IdentityAwareA2aExecutor agentExecutor =
                new IdentityAwareA2aExecutor(agentRunner, properties, identityResolver);
        InMemoryTaskStore taskStore = new InMemoryTaskStore();
        InMemoryPushNotificationConfigStore pushStore = new InMemoryPushNotificationConfigStore();
        DefaultRequestHandler requestHandler = DefaultRequestHandler.create(
                agentExecutor,
                taskStore,
                new InMemoryQueueManager(taskStore),
                pushStore,
                new BasePushNotificationSender(pushStore),
                executor);
        // 框架 AgentScopeA2aRequestHandler 同款超时设置：不设置则 blocking A2A 请求立即 innerError。
        setField(requestHandler, "agentCompletionTimeoutSeconds", 60);
        setField(requestHandler, "consumptionCompletionTimeoutSeconds", 10);
        this.transportProperties = Set.of(transport);
        this.agentCard = new AgentScopeAgentCardConverter()
                .createAgentCard(configurableCard, agentRunner, this.transportProperties);
        JSONRPCHandler jsonRpcHandler = new JSONRPCHandler(agentCard, requestHandler, executor);
        this.transportWrapper = new JsonRpcTransportWrapper(jsonRpcHandler);
        this.agentRegistry = new AgentRegistryService(registries);
    }

    /** SDK 未提供 timeout 配置入口，沿用框架同款反射设置；失败时静默（与框架一致）。 */
    private static void setField(Object target, String name, int value) {
        try {
            Field field = DefaultRequestHandler.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception ignored) {
            // 与框架 AgentScopeA2aRequestHandler.setTimeoutProperties 同策略。
        }
    }

    /** AgentCard 供发现端点返回。 */
    AgentCard getAgentCard() {
        return agentCard;
    }

    /** 按名取 JSON-RPC transport wrapper（与框架 server 同接口）。 */
    JsonRpcTransportWrapper getTransportWrapper(String name, Class<JsonRpcTransportWrapper> expected) {
        if (!TransportProtocol.JSONRPC.asString().equals(name)) {
            throw new IllegalArgumentException("Transport " + name + " not found.");
        }
        return expected.cast(transportWrapper);
    }

    /** 端点就绪后注册 AgentCard 到配置 registry（与框架 postEndpointReady 同语义）。 */
    void postEndpointReady() {
        agentRegistry.register(agentCard, transportProperties);
    }
}
