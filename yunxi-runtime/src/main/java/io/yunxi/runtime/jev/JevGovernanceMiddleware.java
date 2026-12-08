package io.yunxi.runtime.jev;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.extensions.judge.jev.JevGuardrail.Verdict;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 单一 JEV 治理 Middleware：在 Agent 调用边界做输入 / 输出双防线内容检查。
 *
 * <p>输入检查在委托给执行链之前完成——BLOCK 时直接返回错误流，模型与工具根本不执行；
 * 输出检查用洋葱后处理缓冲事件流中的文本增量，完成后统一检查再向下游发出——代价是失去首字延迟，
 * 因此默认关闭（{@link JevPolicy#checkOutput()}），仅按需启用。
 *
 * <p>判定委托框架 {@code JevGuardrail}（通过注入的 screen 函数），本类不做判定、只做编排与处置：
 * 处置口径由 {@link JevVerdictAction} 单点定义。判定异常一律 fail-observable（审计留痕但不误杀请求）。
 * 身份事实来自 {@link InvocationContext#current()}——入站身份的唯一真相源，不从框架 ctx 复制。
 */
public final class JevGovernanceMiddleware implements MiddlewareBase {

    /** 审计回调：(身份, 判定, 阶段)；由装配层接 AuditSink / 决策表。 */
    public interface AuditSink {
        /** 记录一次判定：verdict 为 null 表示判定异常，phase 为 input / output。 */
        void record(InvocationContext identity, Verdict verdict, String phase);
    }

    /** 判定函数：输入文本 → Verdict；由装配层绑定 JevGuardrail.screen。 */
    public interface Screener {
        /** 对文本做内容判定，返回 Verdict。 */
        Mono<Verdict> screen(String text);
    }

    /** 策略供给器，每次调用读取以支持热更新。 */
    private final java.util.function.Supplier<JevPolicy> policySupplier;
    /** 判定函数，委托框架 JevGuardrail。 */
    private final Screener screener;
    /** 审计回调，记录判定留痕。 */
    private final AuditSink auditSink;

    /** 构造 Middleware：policy 每次调用从配置中心读取（支持热更新）。 */
    public JevGovernanceMiddleware(
            java.util.function.Supplier<JevPolicy> policySupplier,
            Screener screener,
            AuditSink auditSink) {
        this.policySupplier = policySupplier;
        this.screener = screener;
        this.auditSink = auditSink;
    }

    /** 只挂载 Agent 调用扩展点。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_AGENT);
    }

    /** 调用边界：启用时按策略做输入检查，可选地缓冲输出流做输出检查。 */
    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        JevPolicy policy = policySupplier.get();
        if (policy == null || !policy.enabled()) {
            return next.apply(input);
        }
        InvocationContext identity = InvocationContext.current();
        Flux<AgentEvent> result = policy.checkInput()
                ? screen(identity, inputText(input), policy, "input")
                        .thenMany(Flux.defer(() -> next.apply(input)))
                : Flux.defer(() -> next.apply(input));
        if (!policy.checkOutput()) {
            return result;
        }
        return result.transform(upstream -> bufferAndScreen(upstream, identity, policy));
    }

    /** 内容判定（输入/输出共用）：BLOCK 时熔断执行链；判定异常不误杀（与阻断异常严格区分）。 */
    private Mono<Object> screen(
            InvocationContext identity, String text, JevPolicy policy, String phase) {
        return screener.screen(text)
                .flatMap(verdict -> {
                    JevVerdictAction action = JevVerdictAction.of(verdict, policy.blockEnabled());
                    if (action.shouldAudit()) {
                        auditSink.record(identity, verdict, phase);
                    }
                    if (action.shouldBlock()) {
                        return Mono.error(new JevBlockedException(action.auditOutcome(), describe(verdict)));
                    }
                    return Mono.just((Object) verdict);
                })
                .onErrorResume(error -> {
                    if (error instanceof JevBlockedException) {
                        return Mono.error(error);
                    }
                    auditSink.record(identity, null, phase);
                    return Mono.empty();
                });
    }

    /** 输出判定：缓冲文本增量，完成后统一检查，再原样重放所有事件。 */
    private Flux<AgentEvent> bufferAndScreen(
            Flux<AgentEvent> upstream, InvocationContext identity, JevPolicy policy) {
        return upstream.collectList().flatMapMany(events -> {
            String responseText = extractText(events);
            return screen(identity, responseText, policy, "output")
                    .thenMany(Flux.fromIterable(events));
        });
    }

    /** 拼接输入消息的文本内容（每条一行），无消息时返回空串。 */
    private static String inputText(AgentInput input) {
        if (input == null || input.msgs() == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        input.msgs().forEach(msg -> {
            if (msg != null && msg.getTextContent() != null) {
                builder.append(msg.getTextContent()).append('\n');
            }
        });
        return builder.toString();
    }

    /** 从事件流中提取全部文本增量并拼接，用于输出判定。 */
    private static String extractText(List<AgentEvent> events) {
        StringBuilder builder = new StringBuilder();
        for (AgentEvent event : events) {
            if (event instanceof TextBlockDeltaEvent delta && delta.getDelta() != null) {
                builder.append(delta.getDelta());
            }
        }
        return builder.toString();
    }

    /** 生成拒绝详情文本：verdict 为 null 时标记 judge error，否则取触发项。 */
    private static String describe(Verdict verdict) {
        return verdict == null ? "judge error" : String.valueOf(verdict.triggered());
    }
}
