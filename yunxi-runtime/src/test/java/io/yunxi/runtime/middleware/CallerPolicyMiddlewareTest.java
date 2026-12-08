package io.yunxi.runtime.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.Toolkit;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CallerPolicyRule;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * 调用者策略中间件行为契约：无策略透传、deny 工具名 / 参数级规则、allow 白名单、
 * user→app→default 优先级、ask 不拦截、fail-open（镜像读取失败）、fail-closed（匹配异常）、
 * 全拒时不悬挂（next 不被调用）、DENIED 事件与会话状态写入。
 */
class CallerPolicyMiddlewareTest {

    private static final String TENANT = "t1";

    private InMemoryConfigCenter configCenter;
    private AuditSink auditSink;
    private CallerPolicyMiddleware middleware;

    private final List<ActingInput> forwarded = new ArrayList<>();

    private final Function<ActingInput, Flux<AgentEvent>> next = input -> {
        forwarded.add(input);
        return Flux.empty();
    };

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        auditSink = mock(AuditSink.class);
        middleware = new CallerPolicyMiddleware(configCenter, auditSink);
    }

    @AfterEach
    void tearDown() {
        InvocationContext.clear();
    }

    private void bindIdentity(String userId, String appId) {
        InvocationContext.attach(new InvocationContext(
                TENANT, null, userId, appId, "trace-1", Map.of()));
    }

    private static ToolUseBlock call(String id, String toolName, Map<String, Object> input) {
        return new ToolUseBlock(id, toolName, input);
    }

    /** 构造带 toolkit 的 agent：工具名 → ToolBase stub（可覆写 matchRule 行为）。 */
    private Agent agentWith(Map<String, ToolBase> tools) {
        Agent agent = mock(Agent.class);
        Toolkit toolkit = mock(Toolkit.class);
        when(agent.getToolkit()).thenReturn(toolkit);
        when(agent.getName()).thenReturn("test-agent");
        for (Map.Entry<String, ToolBase> e : tools.entrySet()) {
            when(e.getValue().getName()).thenReturn(e.getKey());
            when(toolkit.getTool(e.getKey())).thenReturn((AgentTool) e.getValue());
        }
        when(toolkit.getTool(anyString())).thenAnswer(inv -> {
            ToolBase t = tools.get(inv.getArgument(0, String.class));
            return t == null ? null : (AgentTool) t;
        });
        return agent;
    }

    /** 任意可匹配工具（matchRule 默认走 ToolBase 默认实现：ruleContent==null 才匹配）。 */
    private static ToolBase plainTool(String name) {
        ToolBase tool = mock(ToolBase.class);
        when(tool.getName()).thenReturn(name);
        return tool;
    }

    private static RuntimeContext ctxWithUserId(String userId) {
        RuntimeContext ctx = mock(RuntimeContext.class);
        when(ctx.getUserId()).thenReturn(userId);
        return ctx;
    }

    private CallerPolicy policy(List<CallerPolicyRule> allow, List<CallerPolicyRule> deny,
            List<CallerPolicyRule> ask) {
        CallerPolicy p = new CallerPolicy(TENANT, "user:u1", allow, deny, ask, "2026-12-03T00:00:00Z");
        configCenter.registerCallerPolicy(p);
        return p;
    }

    @Test
    void noPolicyForCaller_passesAllCallsThrough() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        ActingInput input = new ActingInput(List.of(call("c1", "db_query", Map.of())));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(1, forwarded.size());
        assertEquals(List.of("c1"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList(), "无策略 = 无调用者门，全部透传");
    }

    @Test
    void denyByName_deniesCall_andEmitsDeniedEventsAndStateWrite() {
        bindIdentity("u1", "app1");
        AgentState state = mock(AgentState.class);
        List<Msg> contextList = new ArrayList<>();
        when(state.contextMutable()).thenReturn(contextList);
        when(state.getReplyId()).thenReturn("reply-1");
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        when(agent.getAgentState()).thenReturn(state);

        policy(List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of());
        ActingInput input = new ActingInput(List.of(
                call("c1", "db_query", Map.of()),
                call("c2", "web_search", Map.of())));

        List<AgentEvent> events = middleware
                .onActing(agent, ctxWithUserId("u1"), input, next)
                .collectList()
                .block();

        assertEquals(List.of("c2"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList(), "被拒调用必须剔出传给下游的列表");
        assertEquals(3, events.size(), "被拒调用产出 Start/Delta/End 三事件");
        assertTrue(events.get(0) instanceof ToolResultStartEvent start
                && "c1".equals(start.getToolCallId()) && "reply-1".equals(start.getReplyId()));
        assertTrue(events.get(2) instanceof ToolResultEndEvent end
                && end.getState() == ToolResultState.DENIED);
        assertEquals(1, contextList.size(), "DENIED 结果必须写入会话状态（模型可见拒绝原因）");
        verify(auditSink, atLeastOnce()).emit(any(AuditEvent.class));
    }

    @Test
    void denyByParamRule_onlyMatchingInputDenied() {
        bindIdentity("u1", "app1");
        ToolBase dbQuery = mock(ToolBase.class);
        when(dbQuery.getName()).thenReturn("db_query");
        when(dbQuery.matchRule(anyString(), any())).thenAnswer(inv ->
                "users".equals(((Map<?, ?>) inv.getArgument(1)).get("table")));
        Agent agent = agentWith(Map.of("db_query", dbQuery));

        policy(List.of(), List.of(new CallerPolicyRule("db_query", "table=users", null)), List.of());
        ActingInput input = new ActingInput(List.of(
                call("c1", "db_query", Map.of("table", "users")),
                call("c2", "db_query", Map.of("table", "orders"))));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(List.of("c2"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList(), "同工具不同参数：users 拒、orders 过");
    }

    @Test
    void allowWhitelist_unlistedToolDenied_listedToolPasses() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("web_search", plainTool("web_search"),
                "db_query", plainTool("db_query")));

        policy(List.of(new CallerPolicyRule("web_search", null, null)), List.of(), List.of());
        ActingInput input = new ActingInput(List.of(
                call("c1", "web_search", Map.of()),
                call("c2", "db_query", Map.of())));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(List.of("c1"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList(), "白名单非空：清单外工具一律拒绝");
    }

    @Test
    void userScopePolicy_takesPrecedenceOverDefault() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        configCenter.registerCallerPolicy(new CallerPolicy(TENANT, "default",
                List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of(),
                "2026-12-03T00:00:00Z"));
        policy(List.of(new CallerPolicyRule("db_query", null, null)), List.of(), List.of());

        middleware.onActing(agent, ctxWithUserId("u1"),
                new ActingInput(List.of(call("c1", "db_query", Map.of()))), next).blockLast();

        assertEquals(1, forwarded.size(), "user 级策略命中即生效，default 级 deny 不再叠加");
    }

    @Test
    void askList_doesNotIntercept() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("deploy_tool", plainTool("deploy_tool")));

        policy(List.of(), List.of(), List.of(new CallerPolicyRule("deploy_tool", null, null)));
        ActingInput input = new ActingInput(List.of(call("c1", "deploy_tool", Map.of())));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(1, forwarded.size(), "ask 清单不拦截，交由框架定义门 / HITL 处置");
        assertEquals(List.of("c1"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList());
    }

    @Test
    void policyReadFailure_failOpen_passesAllCalls() {
        bindIdentity("u1", "app1");
        ConfigCenter failing = mock(io.yunxi.config.ConfigCenter.class);
        when(failing.getCallerPolicy(anyString(), anyString()))
                .thenThrow(new IllegalStateException("mirror unavailable"));
        CallerPolicyMiddleware failingMiddleware = new CallerPolicyMiddleware(failing, auditSink);
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        ActingInput input = new ActingInput(List.of(call("c1", "db_query", Map.of())));

        failingMiddleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(1, forwarded.size(), "策略镜像不可用 → fail-open，定义门照常");
        assertEquals(List.of("c1"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList());
    }

    @Test
    void matchRuleFailure_failClosed_deniesThatCallOnly() {
        bindIdentity("u1", "app1");
        ToolBase broken = mock(ToolBase.class);
        when(broken.getName()).thenReturn("broken_tool");
        when(broken.matchRule(anyString(), any())).thenThrow(new RuntimeException("bad rule"));
        ToolBase healthy = plainTool("healthy_tool");
        Agent agent = agentWith(Map.of("broken_tool", broken, "healthy_tool", healthy));

        policy(List.of(), List.of(new CallerPolicyRule("broken_tool", "x=1", null)), List.of());
        ActingInput input = new ActingInput(List.of(
                call("c1", "broken_tool", Map.of()),
                call("c2", "healthy_tool", Map.of())));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(List.of("c2"), forwarded.get(0).toolCalls().stream()
                .map(ToolUseBlock::getId).toList(), "规则匹配异常 → fail-closed 拒绝该调用，其余照常");
    }

    @Test
    void allCallsDenied_nextNeverInvoked_andSessionStillConverges() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        policy(List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of());

        List<AgentEvent> events = middleware
                .onActing(agent, ctxWithUserId("u1"),
                        new ActingInput(List.of(call("c1", "db_query", Map.of()))), next)
                .collectList()
                .block();

        assertEquals(0, forwarded.size(), "全部被拒时不得再调 next（避免空 acting 悬挂框架管线）");
        assertFalse(events.isEmpty(), "但 DENIED 事件必须产出（模型可见、会话收敛）");
    }

    @Test
    void deniedAudit_emitsTenantToolAndReason() {
        bindIdentity("u1", "app1");
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        policy(List.of(), List.of(new CallerPolicyRule("db_query", null, null)), List.of());

        middleware.onActing(agent, ctxWithUserId("u1"),
                new ActingInput(List.of(call("c1", "db_query", Map.of("q", "secret")))), next)
                .blockLast();

        org.mockito.ArgumentCaptor<AuditEvent> captor =
                org.mockito.ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditSink).emit(captor.capture());
        AuditEvent event = captor.getValue();
        assertEquals(CallerPolicyMiddleware.AUDIT_DENIED, event.type());
        assertEquals("u1", event.actor());
        assertEquals(TENANT, event.payload().get("tenantId"));
        assertEquals("db_query", event.payload().get("toolName"));
        assertEquals("c1", event.payload().get("toolCallId"));
        assertTrue(event.payload().containsKey("reason"));
    }

    @Test
    void noTenantIdentity_passesThrough_withoutPolicyLookup() {
        Agent agent = agentWith(Map.of("db_query", plainTool("db_query")));
        ActingInput input = new ActingInput(List.of(call("c1", "db_query", Map.of())));

        middleware.onActing(agent, ctxWithUserId("u1"), input, next).blockLast();

        assertEquals(1, forwarded.size(), "无租户身份 = 无法定位策略，透传");
    }
}
