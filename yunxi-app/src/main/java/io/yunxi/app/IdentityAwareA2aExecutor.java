package io.yunxi.app;

import io.agentscope.core.a2a.server.executor.AgentExecuteProperties;
import io.agentscope.core.a2a.server.executor.AgentScopeAgentExecutor;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.transport.jsonrpc.context.JSONRPCContextKeys;

/**
 * A2A 执行器薄扩展：在框架 executor 线程从入站 headers 显式重建完整身份并 attach，
 * 使 AgentRunner / 执行内核 / 纵深中间件读到与 HTTP 入口一致的身份事实。
 *
 * <p>框架 {@code DefaultRequestHandler} 在不可注入的 executor 线程上调用 {@link AgentExecutor#execute}，
 * HTTP 线程的 ThreadLocal 身份不跨线程。headers 由 Filter 验签覆盖后经 JSON-RPC transport 传入
 * {@code ServerCallContext.state}，本执行器据此重建身份——身份走协议数据，不依赖线程传播假设。
 * 框架 Task / EventQueue / 流式映射语义原样复用 {@code super.execute()}。</p>
 */
final class IdentityAwareA2aExecutor extends AgentScopeAgentExecutor {

    private final A2aIdentityResolver identityResolver;

    IdentityAwareA2aExecutor(AgentRunner agentRunner, AgentExecuteProperties properties,
            A2aIdentityResolver identityResolver) {
        super(agentRunner, properties);
        this.identityResolver = identityResolver;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter emitter) throws A2AError {
        InvocationContext previous = InvocationContext.current();
        try {
            InvocationContext.attach(identityResolver.resolve(headersOf(context)));
            super.execute(context, emitter);
        } finally {
            InvocationContext.attach(previous);
        }
    }

    /** 从协议上下文读取入站 headers（Filter 验签后覆盖写入）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, String> headersOf(RequestContext context) {
        Object raw = context.getCallContext().getState().get(JSONRPCContextKeys.HEADERS_KEY);
        return raw instanceof Map ? (Map<String, String>) raw : Map.of();
    }
}
