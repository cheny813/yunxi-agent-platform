package io.yunxi.app;

import io.agentscope.core.a2a.server.card.AgentScopeAgentCardConverter;
import io.agentscope.core.a2a.server.card.ConfigurableAgentCard;
import io.agentscope.core.a2a.server.executor.AgentExecuteProperties;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.agentscope.core.a2a.server.registry.AgentRegistryService;
import io.agentscope.core.a2a.server.request.AgentScopeA2aRequestHandler;
import io.agentscope.core.a2a.server.transport.TransportProperties;
import io.agentscope.core.a2a.server.transport.jsonrpc.JsonRpcTransportWrapper;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;

/**
 * yunxi 自组 A2A server：Task、事件队列与流式映射由框架 AgentScopeA2aRequestHandler 承担，
 * 执行器替换为 IdentityAwareA2aExecutor，使完整身份进入实际执行线程。
 *
 * <p>框架 server builder 只接受身份解析器，无法注入执行器；完整 InvocationContext 需要在执行
 * 线程 attach 并在 finally 恢复，故这里复用框架的 public request-handler builder 与 transport，
 * 不重建协议语义。</p>
 */
final class YunxiA2aServer implements AutoCloseable {

    private final AgentCard agentCard;
    private final JsonRpcTransportWrapper transportWrapper;
    private final AgentRegistryService agentRegistry;
    private final Set<TransportProperties> transportProperties;
    private final AgentScopeA2aRequestHandler requestHandler;

    YunxiA2aServer(AgentRunner agentRunner, ConfigurableAgentCard configurableCard,
            TransportProperties transport, A2aIdentityResolver identityResolver,
            Executor executor,
            List<io.agentscope.core.a2a.server.registry.AgentRegistry> registries) {
        AgentExecuteProperties properties = AgentExecuteProperties.builder().build();
        IdentityAwareA2aExecutor agentExecutor =
                new IdentityAwareA2aExecutor(agentRunner, properties, identityResolver);
        this.requestHandler = AgentScopeA2aRequestHandler.builder()
                .agentExecutor(agentExecutor)
                .agentCompletionTimeoutSeconds(60)
                .consumptionCompletionTimeoutSeconds(10)
                .build();
        this.transportProperties = Set.of(transport);
        this.agentCard = new AgentScopeAgentCardConverter()
                .createAgentCard(configurableCard, agentRunner, this.transportProperties);
        JSONRPCHandler jsonRpcHandler = new JSONRPCHandler(agentCard, requestHandler, executor);
        this.transportWrapper = new JsonRpcTransportWrapper(jsonRpcHandler);
        this.agentRegistry = new AgentRegistryService(registries);
    }

    /** 释放 request handler 持有的执行线程与事件消费线程。 */
    @Override
    public void close() {
        requestHandler.close();
    }

    /** AgentCard 供发现端点返回。 */
    AgentCard getAgentCard() {
        return agentCard;
    }

    /** A2A 协议 SDK 序列化的 AgentCard JSON，避免宿主序列化框架改写协议字段。 */
    String getAgentCardJson() {
        try {
            return JsonUtil.toJson(agentCard);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize the A2A agent card", e);
        }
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
