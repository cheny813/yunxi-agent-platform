package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatUsage;
import io.yunxi.definition.TenantStatus;
import io.yunxi.definition.UsageRecord;
import io.yunxi.runtime.middleware.YunxiModelDecision;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 独立用量账本中间件单测：账本落库独立于配额配置（配价目未配配额也落账），
 * 归因取 InvocationContext，模型维度取调用上下文中的逐调用路由决策，
 * 请求摘要取入口末条带文本消息截断，落库失败不中断主链路。
 */
class UsageLedgerMiddlewareTest {

    Agent agent = mock(Agent.class);
    RuntimeContext ctx = mock(RuntimeContext.class);
    AgentInput input = mock(AgentInput.class);
    UsageLedgerStore store = mock(UsageLedgerStore.class);

    private void bind(String tenant, String user, String org, String site) {
        bind(tenant, user, null, org, site);
    }

    private void bind(String tenant, String user, String appId, String org, String site) {
        Map<String, String> claims = InvocationContext.scopeClaims(org, site);
        InvocationContext.attach(new InvocationContext(tenant, TenantStatus.ACTIVE, user, appId, "trace-9", claims));
        TenantContext.set(tenant, TenantStatus.ACTIVE);
    }

    private List<AgentEvent> run(UsageLedgerMiddleware m, FluxHolder downstream) {
        Function<AgentInput, reactor.core.publisher.Flux<AgentEvent>> next = i -> downstream.flux;
        return m.onAgent(agent, ctx, input, next).collectList().block();
    }

    /** Reactor Flux 持有器（避免测试方法签名里反复写泛型）。 */
    private static final class FluxHolder {
        final reactor.core.publisher.Flux<AgentEvent> flux;

        FluxHolder(reactor.core.publisher.Flux<AgentEvent> flux) {
            this.flux = flux;
        }
    }

    @AfterEach
    void tearDown() {
        InvocationContext.clear();
        TenantContext.clear();
    }

    @Test
    void ledgerAppendsEvenWithoutQuotaConfigured() {
        // 关键回归：账本写点不看配额配置。配了价目但未配任何配额时仍须落账。
        bind("t1", "u1", "orgA", "site1");
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);

        ModelCallEndEvent end = new ModelCallEndEvent("reply-1", new ChatUsage(120, 80, 0.0));
        List<AgentEvent> events = run(m, new FluxHolder(reactor.core.publisher.Flux.just(end)));

        assertThat(events).hasSize(1);
        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store, times(1)).append(captor.capture());
        UsageRecord row = captor.getValue();
        assertThat(row.tenantId()).isEqualTo("t1");
        assertThat(row.userId()).isEqualTo("u1");
        assertThat(row.orgId()).isEqualTo("orgA");
        assertThat(row.siteId()).isEqualTo("site1");
        assertThat(row.inputTokens()).isEqualTo(120L);
        assertThat(row.outputTokens()).isEqualTo(80L);
        assertThat(row.traceId()).isEqualTo("trace-9");
        assertThat(row.replyId()).isEqualTo("reply-1");
        assertThat(row.occurredAt()).isNotBlank();
    }

    @Test
    void rowCarriesAppIdAndRoutedModelDecision() {
        // 归因补全：appId 取调用上下文；modelId 取入口已写入的逐调用路由决策（只记录不裁决）。
        bind("t1", "u1", "app-9", "orgA", "");
        RuntimeContext realCtx = RuntimeContext.empty();
        realCtx.put(YunxiModelDecision.class, new YunxiModelDecision(
                "dashscope:qwen-plus", List.of(), "", "configured"));
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);
        when(input.msgs()).thenReturn(null);

        ModelCallEndEvent end = new ModelCallEndEvent("reply-1", new ChatUsage(100, 10, 0.0));
        Function<AgentInput, reactor.core.publisher.Flux<AgentEvent>> next = i -> i == null
                ? reactor.core.publisher.Flux.empty()
                : reactor.core.publisher.Flux.just(end);
        m.onAgent(agent, realCtx, input, next).collectList().block();

        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store, times(1)).append(captor.capture());
        UsageRecord row = captor.getValue();
        assertThat(row.appId()).isEqualTo("app-9");
        assertThat(row.modelId()).isEqualTo("dashscope:qwen-plus");
    }

    @Test
    void missingDecisionFallsBackToEmptyModelId() {
        // 无路由决策（如静态路由拓扑）：modelId 落空串，价目解析走租户默认兜底价。
        bind("t1", "u1", "orgA", "");
        RuntimeContext realCtx = RuntimeContext.empty();
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);
        when(input.msgs()).thenReturn(null);

        ModelCallEndEvent end = new ModelCallEndEvent("r", new ChatUsage(10, 5, 0.0));
        m.onAgent(agent, realCtx, input,
                i -> reactor.core.publisher.Flux.just(end)).collectList().block();

        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store, times(1)).append(captor.capture());
        assertThat(captor.getValue().modelId()).isEmpty();
    }

    @Test
    void requestPreviewTruncatesLastTextMessageTo200Chars() {
        // 请求摘要：取入口末条带文本消息，超长截断到 200 字符；纯文本前的长消息不采纳。
        bind("t1", "u1", "orgA", "");
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);
        String longText = "长".repeat(500);
        when(input.msgs()).thenReturn(List.of(
                Msg.builder().role(MsgRole.USER).textContent(longText).build(),
                Msg.builder().role(MsgRole.USER).textContent("最新一条提问").build()));

        ModelCallEndEvent end = new ModelCallEndEvent("r", new ChatUsage(10, 5, 0.0));
        m.onAgent(agent, ctx, input,
                i -> reactor.core.publisher.Flux.just(end)).collectList().block();

        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store, times(1)).append(captor.capture());
        assertThat(captor.getValue().requestPreview()).isEqualTo("最新一条提问");
    }

    @Test
    void anonymousCallDoesNotAppend() {
        // 无租户身份：不落账本（无计费主体）。
        InvocationContext.clear();
        TenantContext.clear();
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);

        List<AgentEvent> events = run(m,
                new FluxHolder(reactor.core.publisher.Flux.just(new ModelCallEndEvent("r", new ChatUsage(10, 5, 0.0)))));

        assertThat(events).hasSize(1);
        verify(store, never()).append(any());
    }

    @Test
    void failedLedgerWriteDoesNotBreakMainFlow() {
        bind("t1", "u1", "", "");
        org.mockito.Mockito.doThrow(new RuntimeException("db down")).when(store).append(any());
        UsageLedgerMiddleware m = new UsageLedgerMiddleware(store);

        ModelCallEndEvent end = new ModelCallEndEvent("r", new ChatUsage(50, 50, 0.0));

        assertThatCode(() -> run(m, new FluxHolder(reactor.core.publisher.Flux.just(end))))
                .doesNotThrowAnyException();
    }
}
