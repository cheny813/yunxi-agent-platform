package io.yunxi.app.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 身份观测中间件：在 Agent 入口快照一次身份即 upsert（不依赖模型事件，覆盖无模型调用请求），
 * 落库失败不中断主链路，匿名调用不观测。
 */
class CallIdentityObservationMiddlewareTest {

    Agent agent = mock(Agent.class);
    RuntimeContext ctx = mock(RuntimeContext.class);
    AgentInput input = mock(AgentInput.class);
    IdentityCatalogStore store = mock(IdentityCatalogStore.class);

    private final Function<AgentInput, reactor.core.publisher.Flux<AgentEvent>> next =
            ignored -> reactor.core.publisher.Flux.empty();

    @AfterEach
    void cleanUp() {
        InvocationContext.clear();
    }

    private void bind(String tenant, String app, String org, String site, String user,
            String reportedOrg, String reportedOrgName, String reportedUserName) {
        Map<String, String> claims = new HashMap<>();
        if (org != null && !org.isEmpty()) {
            claims.put(InvocationContext.CLAIM_ORG_ID, org);
        }
        if (site != null && !site.isEmpty()) {
            claims.put(InvocationContext.CLAIM_SITE_ID, site);
        }
        if (reportedOrg != null && !reportedOrg.isEmpty()) {
            claims.put(InvocationContext.CLAIM_REPORTED_ORG_ID, reportedOrg);
        }
        if (reportedOrgName != null && !reportedOrgName.isEmpty()) {
            claims.put(InvocationContext.CLAIM_REPORTED_ORG_NAME, reportedOrgName);
        }
        if (reportedUserName != null && !reportedUserName.isEmpty()) {
            claims.put(InvocationContext.CLAIM_REPORTED_USER_NAME, reportedUserName);
        }
        InvocationContext.attach(new InvocationContext(
                tenant, null, user, app, "trace-1", claims));
    }

    @Test
    void observesAtEntryWithVerifiedScopeAndReportedNames() {
        bind("t1", "app1", "org-9", "site-3", "u1", "reported-org", "康养总院", "张三");
        CallIdentityObservationMiddleware middleware = new CallIdentityObservationMiddleware(store);

        assertThat(middleware.activePoints()).contains(MiddlewareBase.ExtensionPoint.ON_AGENT);

        middleware.onAgent(agent, ctx, input, next);

        ArgumentCaptor<CallIdentityObservation> captor =
                ArgumentCaptor.forClass(CallIdentityObservation.class);
        verify(store).upsert(captor.capture());
        CallIdentityObservation row = captor.getValue();
        assertThat(row.tenantId()).isEqualTo("t1");
        assertThat(row.appId()).isEqualTo("app1");
        assertThat(row.orgId()).isEqualTo("org-9");
        assertThat(row.siteId()).isEqualTo("site-3");
        assertThat(row.userId()).isEqualTo("u1");
        assertThat(row.orgName()).isEqualTo("康养总院");
        assertThat(row.userName()).isEqualTo("张三");
        assertThat(row.firstSeenAt()).isNotBlank();
        assertThat(row.lastSeenAt()).isEqualTo(row.firstSeenAt());
    }

    @Test
    void fallsBackToReportedOrgWhenVerifiedOrgEmpty() {
        bind("t1", "app1", "", "", "u1", "self-org", "自报机构", "王五");
        CallIdentityObservationMiddleware middleware = new CallIdentityObservationMiddleware(store);

        middleware.onAgent(agent, ctx, input, next);

        ArgumentCaptor<CallIdentityObservation> captor =
                ArgumentCaptor.forClass(CallIdentityObservation.class);
        verify(store).upsert(captor.capture());
        assertThat(captor.getValue().orgId()).isEqualTo("self-org");
    }

    @Test
    void anonymousCallIsNotObserved() {
        InvocationContext.clear();
        CallIdentityObservationMiddleware middleware = new CallIdentityObservationMiddleware(store);

        middleware.onAgent(agent, ctx, input, next);

        verify(store, never()).upsert(any());
    }

    @Test
    void failedWriteDoesNotBreakMainFlow() {
        bind("t1", "app1", "", "", "u1", "", "", "");
        doThrow(new RuntimeException("db down")).when(store).upsert(any());
        CallIdentityObservationMiddleware middleware = new CallIdentityObservationMiddleware(store);

        assertThatCode(() -> middleware.onAgent(agent, ctx, input, next))
                .doesNotThrowAnyException();
    }
}
