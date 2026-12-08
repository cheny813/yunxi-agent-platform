package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.MiddlewareBase.ExtensionPoint;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolResultMessageBuilder;
import io.agentscope.core.tool.Toolkit;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CallerPolicyRule;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 调用者策略中间件：在工具执行前按「调用者策略」（配置平面 kind=caller_policy）对模型发起的
 * 每个工具调用做参数级出站授权，是定义门（构建期工具名级注入）之外的运行期第二道门。
 *
 * <p>判定语义 = 定义门 AND 调用者门：本中间件只做数据驱动的清单 / 规则匹配——</p>
 * <ul>
 *   <li>策略解析：按 {@code user:&lt;userId&gt;} → {@code app:&lt;appId&gt;} → {@code default}
 *       顺序取首个命中的策略；未命中 = 该调用者无调用者门，全部透传（定义门照常）；</li>
 *   <li>deny 清单：工具名命中且参数规则匹配（或规则不限参数）→ 该调用拒绝；</li>
 *   <li>allow 清单：非空时为白名单——工具未被任何 allow 规则覆盖 → 该调用拒绝；</li>
 *   <li>ask 清单：不拦截，交由框架定义门 / HITL 确认流程处置。</li>
 * </ul>
 *
 * <p>参数规则语义复用工具原生 {@code ToolBase.matchRule}（经 toolkit 取工具实例，不重写匹配器）；
 * 工具非 ToolBase 或未覆写 matchRule 时，非 null 规则视为「无法判定」按不匹配处理（fail-open，
 * 能力缺口属工具实现责任）。被拒调用剔出传给下游的列表，并按框架同款形态自产 DENIED 工具结果
 * （写入会话状态 + Start/Delta/End 三事件），模型可见拒绝原因、可继续对话，不悬挂不截断会话。</p>
 *
 * <p>失败语义：策略读取异常 → fail-open（WARN + 跳过调用者门，定义门照常）；单个调用的规则
 * 匹配异常 → fail-closed（拒绝该调用并给出明确原因）。不建引擎实例、不改写参数、不修改持久化
 * AgentState 的原有内容。</p>
 */
public final class CallerPolicyMiddleware implements MiddlewareBase {

    /** 执行顺序：高于框架默认（1）与 JEV 自动模式（0），使调用者门先于其余中间件判定。 */
    public static final int ORDER = 100;

    /** 审计事件类型：调用者策略拒绝工具调用。 */
    public static final String AUDIT_DENIED = "tool_call.denied_by_caller_policy";

    /** 调用者范围 scope：默认（租户级兜底）。 */
    public static final String SCOPE_DEFAULT = "default";

    /** 拒绝工具时回给模型的消息模板：%s 依次为工具名与可选原因后缀。 */
    static final String DENY_MESSAGE_TEMPLATE =
            "Blocked by caller policy: tool '%s' is not permitted for this caller%s.";

    /** 日志器，记录策略读取失败（fail-open）与规则匹配异常（fail-closed）。 */
    private static final Logger log = LoggerFactory.getLogger(CallerPolicyMiddleware.class);
    /** 无 AgentState 时自产 DENIED 事件使用的回复 id 兜底值。 */
    private static final String FALLBACK_REPLY_ID = "caller-policy";

    /** 配置中心，提供按租户与 scope 查询调用者策略。 */
    private final ConfigCenter configCenter;
    /** 审计汇点，可为 null（缺省跳过拒绝审计）。 */
    private final AuditSink auditSink;

    /** 基于配置中心与审计汇点构造中间件。 */
    public CallerPolicyMiddleware(ConfigCenter configCenter, AuditSink auditSink) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 只挂载工具执行扩展点。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_ACTING);
    }

    /** 返回中间件顺序，固定等于 ORDER。 */
    @Override
    public int order() {
        return ORDER;
    }

    /** 工具执行入口：按调用者策略逐个工具做参数级授权，拒绝者自产 DENIED 结果后放行其余。 */
    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            List<ToolUseBlock> toolCalls = input == null ? List.of() : input.toolCalls();
            if (toolCalls == null || toolCalls.isEmpty()) {
                return next.apply(input);
            }

            CallerPolicy policy = resolvePolicy(ctx);
            if (policy == null) {
                return next.apply(input);
            }

            List<ToolUseBlock> survivors = new ArrayList<>();
            List<ToolUseBlock> denied = new ArrayList<>();
            Map<String, String> denyReasons = new LinkedHashMap<>();
            for (ToolUseBlock call : toolCalls) {
                if (call == null) {
                    continue;
                }
                Decision decision = evaluate(policy, agent, call);
                if (decision.allowed()) {
                    survivors.add(call);
                } else {
                    denied.add(call);
                    denyReasons.put(call.getId(), decision.reason());
                }
            }

            if (denied.isEmpty()) {
                return next.apply(survivors.size() == toolCalls.size()
                        ? input
                        : new ActingInput(survivors));
            }

            AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
            auditDenied(ctx, denied, denyReasons);
            Flux<AgentEvent> deniedEvents = deniedEvents(denied, denyReasons, state, agent);
            if (survivors.isEmpty()) {
                return deniedEvents;
            }
            return deniedEvents.concatWith(Flux.defer(() -> next.apply(new ActingInput(survivors))));
        });
    }

    /**
     * 策略解析：user → app → default 顺序取首个命中；读取异常 fail-open（返回 null 透传）。
     * 身份来源：userId 取框架归一值（ctx），tenantId/appId 取调用者身份事实（InvocationContext）。
     */
    private CallerPolicy resolvePolicy(RuntimeContext ctx) {
        InvocationContext identity = InvocationContext.current();
        String tenantId = identity == null ? null : identity.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        String userId = ctx != null && ctx.getUserId() != null && !ctx.getUserId().isBlank()
                ? ctx.getUserId()
                : identity == null ? null : identity.userId();
        String appId = identity == null ? null : identity.appId();

        List<String> candidates = new ArrayList<>();
        if (userId != null && !userId.isBlank()) {
            candidates.add("user:" + userId);
        }
        if (appId != null && !appId.isBlank()) {
            candidates.add("app:" + appId);
        }
        candidates.add(SCOPE_DEFAULT);

        for (String scope : candidates) {
            try {
                CallerPolicy policy = configCenter.getCallerPolicy(tenantId, scope).orElse(null);
                if (policy != null) {
                    return policy;
                }
            } catch (Exception e) {
                log.warn("调用者策略镜像读取失败，fail-open 跳过调用者门（定义门照常）：tenant={} scope={}",
                        tenantId, scope, e);
                return null;
            }
        }
        return null;
    }

    /** 单调用判定：deny 黑名单 + allow 白名单；匹配异常 fail-closed 拒绝该调用。 */
    private Decision evaluate(CallerPolicy policy, Agent agent, ToolUseBlock call) {
        try {
            String denyReason = denyViolation(policy, agent, call);
            if (denyReason != null) {
                return Decision.deny(denyReason);
            }
            String allowReason = allowViolation(policy, agent, call);
            if (allowReason != null) {
                return Decision.deny(allowReason);
            }
            return Decision.allow();
        } catch (Exception e) {
            log.warn("调用者策略匹配异常，fail-closed 拒绝该调用：tool={} callId={}",
                    call.getName(), call.getId(), e);
            return Decision.deny("caller policy evaluation failed: " + e.getMessage());
        }
    }

    /** deny 黑名单命中返回拒绝原因，未命中返回 null。 */
    private String denyViolation(CallerPolicy policy, Agent agent, ToolUseBlock call) {
        for (CallerPolicyRule rule : policy.deny()) {
            if (ruleMatches(rule, agent, call)) {
                return rule.ruleContent() == null
                        ? "tool '%s' is in the deny list".formatted(call.getName())
                        : "parameters violate deny rule for tool '%s'".formatted(call.getName());
            }
        }
        return null;
    }

    /** allow 白名单未覆盖返回拒绝原因，已覆盖（或白名单为空）返回 null。 */
    private String allowViolation(CallerPolicy policy, Agent agent, ToolUseBlock call) {
        if (policy.allow().isEmpty()) {
            return null;
        }
        for (CallerPolicyRule rule : policy.allow()) {
            if (ruleMatches(rule, agent, call)) {
                return null;
            }
        }
        return "tool '%s' is not in the allow list".formatted(call.getName());
    }

    /**
     * 规则匹配：工具名精确相等 + 参数规则按工具原生 matchRule 语义；规则不限参数（null）时
     * 仅按工具名判定。工具实例缺失或非 ToolBase（或未覆写 matchRule）时，非 null 规则视为
     * 无法判定 → 不匹配（fail-open，能力缺口属工具实现责任）。
     */
    private boolean ruleMatches(CallerPolicyRule rule, Agent agent, ToolUseBlock call) {
        if (!rule.toolName().equals(call.getName())) {
            return false;
        }
        if (rule.ruleContent() == null) {
            return true;
        }
        ToolBase tool = resolveToolBase(agent, call.getName());
        return tool != null && tool.matchRule(rule.ruleContent(), call.getInput());
    }

    /** 经 toolkit 取工具实例；仅 ToolBase 实现可承载参数规则语义，其余返回 null。 */
    private ToolBase resolveToolBase(Agent agent, String toolName) {
        if (agent == null) {
            return null;
        }
        Toolkit toolkit = agent.getToolkit();
        if (toolkit == null) {
            return null;
        }
        AgentTool tool = toolkit.getTool(toolName);
        return tool instanceof ToolBase toolBase ? toolBase : null;
    }

    /** 框架同款 DENIED 工具结果：写入会话状态（模型可见）+ Start/Delta/End 三事件。 */
    private Flux<AgentEvent> deniedEvents(
            List<ToolUseBlock> denied,
            Map<String, String> denyReasons,
            AgentState state,
            Agent agent) {
        return Flux.defer(() -> {
            String replyId = state == null ? FALLBACK_REPLY_ID : state.getReplyId();
            String agentName = agent != null && agent.getName() != null ? agent.getName() : "agent";
            List<AgentEvent> events = new ArrayList<>();
            for (ToolUseBlock call : denied) {
                String reason = denyReasons.getOrDefault(call.getId(), "denied by caller policy");
                String message = DENY_MESSAGE_TEMPLATE.formatted(call.getName(), reasonMessage(reason));
                ToolResultBlock result = ToolResultBlock.text(message)
                        .withIdAndName(call.getId(), call.getName())
                        .withState(ToolResultState.DENIED);
                Msg msg = ToolResultMessageBuilder.buildToolResultMsg(result, call, agentName);
                if (state != null) {
                    state.contextMutable().add(msg);
                }
                events.add(new ToolResultStartEvent(replyId, call.getId(), call.getName()));
                events.add(new ToolResultTextDeltaEvent(replyId, call.getId(), call.getName(), message));
                events.add(new ToolResultEndEvent(replyId, call.getId(), call.getName(),
                        ToolResultState.DENIED));
            }
            return Flux.fromIterable(events);
        });
    }

    /** 把拒绝原因格式化为消息后缀，空原因返回空串。 */
    private static String reasonMessage(String reason) {
        return reason == null || reason.isBlank() ? "" : " (" + reason + ")";
    }

    /** 拒绝写审计汇（可选依赖，缺省静默跳过——审计不阻塞主链路）。 */
    private void auditDenied(
            RuntimeContext ctx, List<ToolUseBlock> denied, Map<String, String> denyReasons) {
        if (auditSink == null || denied.isEmpty()) {
            return;
        }
        InvocationContext identity = InvocationContext.current();
        try {
            for (ToolUseBlock call : denied) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("tenantId", identity == null ? null : identity.tenantId());
                payload.put("toolCallId", call.getId());
                payload.put("toolName", call.getName());
                payload.put("reason", denyReasons.get(call.getId()));
                payload.put("input", call.getInput());
                auditSink.emit(new AuditEvent(
                        AUDIT_DENIED,
                        ctx == null ? null : ctx.getUserId(),
                        Instant.now(),
                        payload));
            }
        } catch (Exception e) {
            log.warn("调用者策略拒绝审计写入失败（不影响拒绝语义）：", e);
        }
    }

    /** 单调用判定产物。 */
    private record Decision(
            /** 是否放行：true 放行、false 拒绝。 */
            boolean allowed,
            /** 拒绝原因，放行时为 null。 */
            String reason) {

        /** 构造放行判定。 */
        static Decision allow() {
            return new Decision(true, null);
        }

        /** 构造拒绝判定，携带原因。 */
        static Decision deny(String reason) {
            return new Decision(false, reason);
        }
    }
}
