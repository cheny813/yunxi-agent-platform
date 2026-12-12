package io.yunxi.runtime.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolInvocation;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CallerPolicyRule;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/**
 * 调用者策略拦截器行为契约：无策略透传、deny 工具名/参数级规则、allow 白名单、
 * user→app→default 优先级、ask 不拦截、fail-open（镜像读取失败）、fail-closed（匹配异常）、
 * 无租户身份透传。
 *
 * <p>DENIED 结果语义（id/name 回填、会话状态写入、Start/Delta/End 事件）由框架 ToolExecutor 提供。</p>
 */
class CallerPolicyMiddlewareTest {

    private static final String TENANT = "t1";

    private InMemoryConfigCenter configCenter;
    private CallerPolicyInterceptor interceptor;
    private final AtomicInteger nextCalls = new AtomicInteger();

    private final Function<ToolInvocation, Mono<ToolResultBlock>> next = invocation -> {
        nextCalls.incrementAndGet();
        return Mono.just(ToolResultBlock.text("passthrough"));
    };

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        interceptor = new CallerPolicyInterceptor(configCenter);
        nextCalls.set(0);
    }

    @AfterEach
    void tearDown() {
        InvocationContext.clear();
    }

    private void bindIdentity(String userId, String appId) {
        InvocationContext.attach(new InvocationContext(
                TENANT, null, userId, appId, "trace-1", Map.of()));
    }

    private static ToolInvocation invocation(String toolName, AgentTool tool, Map<String, Object> input) {
        return new ToolInvocation(toolName, tool, input, null, "agent-1", "test-agent");
    }

    private static ToolBase plainTool(String name) {
        ToolBase tool = mock(ToolBase.class);
        when(tool.getName()).thenReturn(name);
        return tool;
    }

    private CallerPolicy policy(List<CallerPolicyRule> allow, List<CallerPolicyRule> deny,
            List<CallerPolicyRule> ask) {
        CallerPolicy p = new CallerPolicy(TENANT, "user:u1", allow, deny, ask, "2026-12-03T00:00:00Z");
        configCenter.registerCallerPolicy(p);
        return p;
    }

    private ToolResultBlock call(String toolName, AgentTool tool, Map<String, Object> input) {
        return interceptor.intercept(invocation(toolName, tool, input), next).block();
    }

    private void assertPassedThrough(ToolResultBlock result) {
        assertNotNull(result);
        assertNotEquals(ToolResultState.DENIED, result.getState(), "放行时不应带 DENIED 状态");
        assertEquals(1, nextCalls.get(), "放行必须调用 next");
    }

    private void assertDenied(ToolResultBlock result) {
        assertNotNull(result);
        assertEquals(ToolResultState.DENIED, result.getState());
        assertEquals(0, nextCalls.get(), "拒绝不得调用 next（工具不执行）");
    }

    @Test
    void noPolicyForCaller_passesAllCallsThrough() {
        bindIdentity("u1", "app1");
        assertPassedThrough(call("db_query", plainTool("db_query"), Map.of()));
    }

    @Test
    void denyByName_deniesCall() {
        bindIdentity("u1", "app1");
        policy(List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of());
        assertDenied(call("db_query", plainTool("db_query"), Map.of()));
    }

    @Test
    void denyByParamRule_onlyMatchingInputDenied() {
        bindIdentity("u1", "app1");
        ToolBase dbQuery = mock(ToolBase.class);
        when(dbQuery.getName()).thenReturn("db_query");
        when(dbQuery.matchRule(anyString(), org.mockito.ArgumentMatchers.<Map<String, Object>>any()))
                .thenAnswer(inv -> "users".equals(((Map<?, ?>) inv.getArgument(1)).get("table")));
        policy(List.of(), List.of(new CallerPolicyRule("db_query", "table=users", null)), List.of());
        ToolResultBlock denied = call("db_query", dbQuery, Map.of("table", "users"));
        assertEquals(ToolResultState.DENIED, denied.getState());

        nextCalls.set(0);
        assertPassedThrough(call("db_query", dbQuery, Map.of("table", "orders")));
    }

    @Test
    void paramRuleOnToolWithoutMatchRuleSupport_passesThrough() {
        bindIdentity("u1", "app1");
        policy(List.of(), List.of(new CallerPolicyRule("db_query", "table=users", null)), List.of());

        assertPassedThrough(call("db_query", plainTool("db_query"), Map.of("table", "users")));
    }

    @Test
    void allowWhitelist_unlistedToolDenied_listedToolPasses() {
        bindIdentity("u1", "app1");
        policy(List.of(new CallerPolicyRule("web_search", null, null)), List.of(), List.of());
        assertPassedThrough(call("web_search", plainTool("web_search"), Map.of()));
        nextCalls.set(0);
        assertDenied(call("db_query", plainTool("db_query"), Map.of()));
    }

    @Test
    void userScopePolicy_takesPrecedenceOverDefault() {
        bindIdentity("u1", "app1");
        configCenter.registerCallerPolicy(new CallerPolicy(TENANT, "default",
                List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of(),
                "2026-12-03T00:00:00Z"));
        policy(List.of(new CallerPolicyRule("db_query", null, null)), List.of(), List.of());
        assertPassedThrough(call("db_query", plainTool("db_query"), Map.of()),
                "user 级策略命中即生效，default 级 deny 不再叠加");
    }

    @Test
    void askList_doesNotIntercept() {
        bindIdentity("u1", "app1");
        policy(List.of(), List.of(), List.of(new CallerPolicyRule("deploy_tool", null, null)));
        assertPassedThrough(call("deploy_tool", plainTool("deploy_tool"), Map.of()));
    }

    @Test
    void policyReadFailure_failOpen_passesAllCalls() {
        bindIdentity("u1", "app1");
        ConfigCenter failing = mock(ConfigCenter.class);
        when(failing.getCallerPolicy(anyString(), anyString()))
                .thenThrow(new IllegalStateException("mirror unavailable"));
        CallerPolicyInterceptor failingInterceptor = new CallerPolicyInterceptor(failing);
        ToolResultBlock result = failingInterceptor
                .intercept(invocation("db_query", plainTool("db_query"), Map.of()), next).block();
        assertNotNull(result);
        assertEquals(1, nextCalls.get(), "策略镜像不可用 → fail-open，定义门照常");
    }

    @Test
    void matchRuleFailure_failClosed_deniesThatCallOnly() {
        bindIdentity("u1", "app1");
        ToolBase broken = mock(ToolBase.class);
        when(broken.getName()).thenReturn("broken_tool");
        when(broken.matchRule(anyString(), org.mockito.ArgumentMatchers.<Map<String, Object>>any()))
                .thenThrow(new RuntimeException("bad rule"));
        policy(List.of(), List.of(new CallerPolicyRule("broken_tool", "x=1", null)), List.of());
        assertDenied(call("broken_tool", broken, Map.of()));

        nextCalls.set(0);
        assertPassedThrough(call("healthy_tool", plainTool("healthy_tool"), Map.of()));
    }

    @Test
    void noTenantIdentity_passesThrough_withoutPolicyLookup() {
        InvocationContext.clear();
        assertPassedThrough(call("db_query", plainTool("db_query"), Map.of()));
    }

    /** 重载断言：携带自定义消息（用于 userScope 优先级可读性）。 */
    private void assertPassedThrough(ToolResultBlock result, String message) {
        assertNotNull(result, message);
        assertNotEquals(ToolResultState.DENIED, result.getState(), message);
        assertEquals(1, nextCalls.get(), message);
    }
}
