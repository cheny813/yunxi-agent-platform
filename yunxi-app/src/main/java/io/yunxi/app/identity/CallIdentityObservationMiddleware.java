package io.yunxi.app.identity;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.observability.IsoTimestamps;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 调用身份观测中间件（协议无关横切，挂入 {@code protocolAgnosticMiddlewares} 单一接线点）。
 *
 * <p>在 Agent 调用入口从 {@link InvocationContext} 快照一次身份即 upsert——不依赖
 * {@code ModelCallEndEvent}，因此没有模型调用的请求同样被观测。身份取自入站快照，
 * 不从请求头或 ThreadLocal 二次读取。匿名调用（无租户）不观测。
 *
 * <p>机构 scope 优先取验签 org，验签为空时取第三方自报 org（未验签，仅用于候选/展示）；
 * 机构名与用户名取第三方自报展示值，不参与身份判定。落库失败 fail-observable：
 * WARN + 失败计数，不中断主链路。
 */
public class CallIdentityObservationMiddleware implements MiddlewareBase {

    /** 落库降级告警入口。 */
    private static final Logger log = LoggerFactory.getLogger(CallIdentityObservationMiddleware.class);
    /** 落地失败累计（仅计入 WARN 日志，供运维检索；不阻断主链路）。 */
    private final AtomicLong failureCount = new AtomicLong();

    /** 观测存储出口。 */
    private final IdentityCatalogStore store;

    /** 注入观测存储构造中间件。 */
    public CallIdentityObservationMiddleware(IdentityCatalogStore store) {
        this.store = store;
    }

    /** 只挂 Agent 调用入口扩展点（入口即观测，不改事件流）。 */
    @Override
    public Set<MiddlewareBase.ExtensionPoint> activePoints() {
        return EnumSet.of(MiddlewareBase.ExtensionPoint.ON_AGENT);
    }

    /** 洋葱链层级：98，与用量账本同级入口快照，二者职责独立、顺序无副作用。 */
    @Override
    public int order() {
        return 98;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // 入口快照身份：异步事件流执行线程不保证持有入站 ThreadLocal。
        InvocationContext invocation = InvocationContext.current();
        String tenant = invocation == null ? null : invocation.tenantId();
        if (tenant == null || tenant.isBlank()) {
            return next.apply(input); // 匿名调用无观测主体。
        }
        String verifiedOrg = invocation.orgId();
        String orgId = verifiedOrg == null || verifiedOrg.isEmpty()
                ? invocation.reportedOrgId() : verifiedOrg;
        String seenAt = IsoTimestamps.fixedWidth(Instant.now());
        CallIdentityObservation row = new CallIdentityObservation(
                tenant,
                nullToEmpty(invocation.appId()),
                orgId,
                invocation.siteId(),
                nullToEmpty(invocation.userId()),
                invocation.reportedOrgName(),
                invocation.reportedUserName(),
                seenAt,
                seenAt);
        try {
            store.upsert(row);
        } catch (RuntimeException e) {
            long failures = failureCount.incrementAndGet();
            log.warn("[身份观测] 落库失败（已累计 {} 次），不中断调用：tenant={} app={} trace={}：{}",
                    failures, tenant, row.appId(), invocation.traceId(), e.getMessage());
        }
        return next.apply(input);
    }

    /** null 归一为空串（无归属维度落空串，与 schema 默认值一致）。 */
    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
