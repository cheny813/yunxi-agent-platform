package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.a2a.server.ServerCallContext;
import io.a2a.server.agentexecution.RequestContext;
import io.a2a.server.events.EventQueue;
import io.a2a.transport.jsonrpc.context.JSONRPCContextKeys;
import io.agentscope.core.a2a.server.executor.AgentExecuteProperties;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A2A 身份下沉验证：执行器在框架 executor 线程从协议 headers 显式重建身份，
 * 使 AgentRunner（继而执行内核与纵深中间件）读到与 HTTP 入口一致的身份事实。
 */
class IdentityAwareA2aExecutorTest {

    @AfterEach
    void clearIdentity() {
        InvocationContext.clear();
    }

    @Test
    void runnerSeesIdentityFromProtocolHeadersDuringExecute() {
        InvocationContext serverIdentity = new InvocationContext(
                "t1", null, "u-1", "app-1", "trace-1", Map.of());
        A2aIdentityResolver resolver = new A2aIdentityResolver();

        Map<String, String> headers = new HashMap<>();
        headers.put(A2aIdentityResolver.IDENTITY_HEADER, A2aIdentityResolver.serialize(serverIdentity));

        io.a2a.spec.Message message = new io.a2a.spec.Message.Builder()
                .role(io.a2a.spec.Message.Role.USER)
                .messageId("m-1")
                .parts(new io.a2a.spec.TextPart("hello"))
                .build();
        io.a2a.spec.MessageSendParams params = new io.a2a.spec.MessageSendParams(
                message,
                new io.a2a.spec.MessageSendConfiguration(null, null, null, null),
                Map.of());

        ServerCallContext callContext = mock(ServerCallContext.class);
        when(callContext.getState()).thenReturn(Map.of(JSONRPCContextKeys.HEADERS_KEY, headers));
        RequestContext requestContext = mock(RequestContext.class);
        when(requestContext.getCallContext()).thenReturn(callContext);
        when(requestContext.getMessage()).thenReturn(message);
        when(requestContext.getParams()).thenReturn(params);

        CapturingRunner runner = new CapturingRunner();
        IdentityAwareA2aExecutor executor = new IdentityAwareA2aExecutor(
                runner, AgentExecuteProperties.builder().build(), resolver);

        // 调用线程预先绑定一个无关身份，验证执行器结束后正确恢复而不是泄漏新身份。
        InvocationContext.attach(new InvocationContext("other", null, "other-user", null, null, Map.of()));
        try {
            executor.execute(requestContext, mock(EventQueue.class));
        } catch (io.a2a.spec.JSONRPCError ignored) {
            // 框架 Task 状态机在 mock RequestContext 下可能抛错；身份断言在 runner 捕获点已完成。
        }

        assertEquals("t1", runner.seenTenant, "runner 必须读到从 headers 重建的租户");
        assertEquals("u-1", runner.seenUser, "runner 必须读到验签后的用户");
        assertEquals("app-1", runner.seenApp);
        assertEquals("trace-1", runner.seenTrace);
        assertEquals("other", InvocationContext.current().tenantId(), "execute 结束须恢复原身份");
    }

    /** 记录 streamEvents 调用瞬间的 ThreadLocal 身份；其余接口方法为 inert。 */
    private static final class CapturingRunner implements AgentRunner {
        String seenTenant;
        String seenUser;
        String seenApp;
        String seenTrace;

        @Override
        public reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent> streamEvents(
                java.util.List<io.agentscope.core.message.Msg> messages,
                io.agentscope.core.a2a.server.executor.runner.AgentRequestOptions options) {
            InvocationContext current = InvocationContext.current();
            seenTenant = current == null ? null : current.tenantId();
            seenUser = current == null ? null : current.userId();
            seenApp = current == null ? null : current.appId();
            seenTrace = current == null ? null : current.traceId();
            return reactor.core.publisher.Flux.empty();
        }

        @Override
        public void stop(String taskId) {}

        @Override
        public String getAgentName() {
            return "capture";
        }

        @Override
        public String getAgentDescription() {
            return "capture";
        }
    }
}
