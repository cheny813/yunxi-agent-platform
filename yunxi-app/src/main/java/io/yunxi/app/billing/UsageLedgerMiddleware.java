package io.yunxi.app.billing;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.definition.UsageRecord;
import io.yunxi.runtime.middleware.YunxiModelDecision;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 用量账本中间件（协议无关横切，挂入 {@code protocolAgnosticMiddlewares} 单一接线点）。
 *
 * <p>职责单一：在每次模型调用结束时把该次调用 append 到账本，作为计费唯一真相源。
 * 每次 {@code ModelCallEndEvent} 记 1 次调用；token 为 0 的调用同样落账，以支撑按次计价。
 * 与 {@code TenantQuotaMiddleware} 的差异——本中间件<strong>常驻</strong>，不看是否配置配额：
 * 配了价目但未配任何配额的租户同样产生账本行，否则无法计费。口径复用
 * {@link io.yunxi.app.tenant.TenantQuotaMiddleware#billableTokens(ModelCallEndEvent)} 的 input+output（子集不重复计）。
 *
 * <p>归因在 Agent 调用入口从 {@link InvocationContext} 快照一次（异步事件流不依赖线程 ThreadLocal），
 * 无租户身份的匿名调用不落账本。模型维度取逐调用路由决策（{@link YunxiModelDecision}，由模型路由
 * 中间件在调用入口写入 {@link RuntimeContext}，本中间件只记录不裁决）；请求摘要取入口末条带文本
 * 消息的前 200 字符，供对账定位。落库失败 fail-observable：WARN + 失败计数，不中断主链路。
 */
public class UsageLedgerMiddleware implements MiddlewareBase {

    /** 落库降级告警入口。 */
    private static final Logger log = LoggerFactory.getLogger(UsageLedgerMiddleware.class);
    /** 请求摘要最大长度（字符）。 */
    private static final int PREVIEW_MAX_CHARS = 200;
    /** 归因解析器（共享策略与默认规则）。 */
    private final UsageAttributionResolver attributionResolver;
    /** 统一账本写入出口。 */
    private final UsageLedgerWriter ledgerWriter;

    /** 便捷构造：按无策略覆盖的默认归因规则写入（等价 AGENT_CHAT 客户默认）。 */
    public UsageLedgerMiddleware(UsageLedgerStore store) {
        this(store, new UsageAttributionResolver(
                new io.yunxi.config.InMemoryConfigCenter(), "yunxi-platform"),
                new UsageLedgerWriter(store));
    }

    /** 生产装配构造：注入共享归因解析器与账本写入器。 */
    public UsageLedgerMiddleware(UsageLedgerStore store, UsageAttributionResolver attributionResolver,
            UsageLedgerWriter ledgerWriter) {
        this.attributionResolver = attributionResolver;
        this.ledgerWriter = ledgerWriter;
    }

    /** 只挂 Agent 调用入口扩展点（经 doOnNext 消费事件流，不改事件内容）。 */
    @Override
    public Set<MiddlewareBase.ExtensionPoint> activePoints() {
        return EnumSet.of(MiddlewareBase.ExtensionPoint.ON_AGENT);
    }

    /** 洋葱链层级：99，位于配额中间件（100）之内一层，二者职责独立、顺序无副作用。 */
    @Override
    public int order() {
        return 99;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // 入口快照身份：异步事件流执行线程不保证持有入站 ThreadLocal。
        InvocationContext invocation = InvocationContext.current();
        String tenant = invocation == null ? null : invocation.tenantId();
        if (tenant == null || tenant.isBlank()) {
            return next.apply(input); // 匿名调用无计费主体，不落账。
        }
        String userId = nullToEmpty(invocation.userId());
        String appId = nullToEmpty(invocation.appId());
        String orgId = invocation.orgId();
        String regionId = invocation.regionId();
        String siteId = invocation.siteId();
        String traceId = resolveTraceId(ctx, invocation);
        String requestPreview = extractPreview(input);

        return next.apply(input).doOnNext(event -> {
            if (!(event instanceof ModelCallEndEvent end)) {
                return;
            }
            long inputTokens = end.getUsage() == null ? 0L : end.getUsage().getInputTokens();
            long outputTokens = end.getUsage() == null ? 0L : (long) end.getUsage().getOutputTokens();
            // 模型决策在事件到达时读取：路由中间件在入口已写入 ctx，逐调用记录不裁决。
            String modelId = nullToEmpty(resolveModelId(ctx));
            try {
                UsageAttribution attribution = attributionResolver.resolve("AGENT_CHAT", invocation,
                        new UsageAttributionResolver.ContextHints(null, orgId, userId, null));
                UsageRecord row = new UsageRecord(tenant, appId, orgId, regionId, siteId, userId,
                        modelId, requestPreview, inputTokens, outputTokens,
                        UsageLedgerStore.fixedWidth(Instant.now()), traceId, end.getReplyId(),
                        attribution.actorType(), attribution.sceneCode(), attribution.costBearerType(),
                        attribution.costBearerId(), attribution.chargeMode());
                ledgerWriter.appendSafely(row);
            } catch (IllegalArgumentException e) {
                log.warn("[用量账本] 归因参数非法跳过该行（不中断模型流）：tenant={} trace={}：{}",
                        tenant, traceId, e.getMessage());
            }
        });
    }

    /** 优先取追踪桥写入的 OTel traceId（与轨迹同源），缺失回退 InvocationContext.traceId。 */
    static String resolveTraceId(RuntimeContext ctx, InvocationContext invocation) {
        io.yunxi.app.observability.TraceIdHolder holder = ctx == null
                ? null : ctx.get(io.yunxi.app.observability.TraceIdHolder.class);
        if (holder != null && holder.traceId() != null && !holder.traceId().isBlank()) {
            return holder.traceId();
        }
        return invocation == null ? "" : nullToEmpty(invocation.traceId());
    }

    /** 从调用上下文读取逐调用路由决策的框架模型 id；无决策返回 null（落库归一为空串）。 */
    public static String resolveModelId(RuntimeContext ctx) {
        if (ctx == null) {
            return null;
        }
        YunxiModelDecision decision = ctx.get(YunxiModelDecision.class);
        return decision == null ? null : decision.primaryModelId();
    }

    /** 取入口末条带文本消息的前 200 字符作请求摘要；无文本消息返回空串。 */
    private static String extractPreview(AgentInput input) {
        if (input == null || input.msgs() == null) {
            return "";
        }
        for (int i = input.msgs().size() - 1; i >= 0; i--) {
            Msg msg = input.msgs().get(i);
            StringBuilder text = new StringBuilder();
            for (TextBlock block : msg.getContentBlocks(TextBlock.class)) {
                text.append(block.getText());
            }
            String trimmed = text.toString().strip();
            if (!trimmed.isEmpty()) {
                return trimmed.length() <= PREVIEW_MAX_CHARS
                        ? trimmed : trimmed.substring(0, PREVIEW_MAX_CHARS);
            }
        }
        return "";
    }

    /** null 归一为空串（无归属维度落空串，与 schema 默认值一致）。 */
    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
