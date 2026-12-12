package io.yunxi.runtime.middleware;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallInterceptor;
import io.agentscope.core.tool.ToolInvocation;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CallerPolicyRule;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * 调用者策略拦截器：在框架 Toolkit 层对每次工具调用做参数级出站授权，是定义门之外的运行期第二道门。
 *
 * <p>判定由框架 {@code ToolCallInterceptor} 承载，DENIED 结果语义、决策记录与拦截顺序由框架提供；
 * 本类只做数据驱动的清单/规则匹配。身份（tenantId/appId/userId）从 {@link InvocationContext} 读取，
 * 策略真相源是配置平面 kind=caller_policy；{@code user → app → default} scope 解析留在产品平面。</p>
 *
 * <p>判定语义：deny 命中即拒；allow 非空时未覆盖即拒；规则匹配异常 fail-closed；策略读取异常 fail-open
 * 透传；未实现参数规则匹配的工具对非 null 规则按不匹配处理。{@code ask} 清单不在本拦截器拦截。</p>
 */
public final class CallerPolicyInterceptor implements ToolCallInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CallerPolicyInterceptor.class);

    /** 拒绝消息模板：%s 依次为工具名与可选原因后缀。 */
    static final String DENY_MESSAGE_TEMPLATE =
            "Blocked by caller policy: tool '%s' is not permitted for this caller%s.";

    private static final String SCOPE_DEFAULT = "default";
    private final ConfigCenter configCenter;

    public CallerPolicyInterceptor(ConfigCenter configCenter) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
    }

    /**  outermost：先于其余拦截器判定。 */
    @Override
    public int order() {
        return 100;
    }

    @Override
    public Mono<ToolResultBlock> intercept(
            ToolInvocation invocation, Function<ToolInvocation, Mono<ToolResultBlock>> next) {
        return Mono.defer(() -> {
            CallerPolicy policy = resolvePolicy();
            if (policy == null) {
                return next.apply(invocation);
            }
            String denyReason = evaluate(policy, invocation);
            if (denyReason == null) {
                return next.apply(invocation);
            }
            String message = DENY_MESSAGE_TEMPLATE.formatted(
                    invocation.toolName(), reasonMessage(denyReason));
            // 不设 id/name：框架 ToolExecutor 对拦截器产出的 DENIED 结果自动回填 toolCall 的 id/name。
            return Mono.just(ToolResultBlock.text(message)
                    .withState(ToolResultState.DENIED));
        });
    }

    /** 从 Reactor Context 身份解析策略：user → app → default 首个命中；读取异常 fail-open。 */
    private CallerPolicy resolvePolicy() {
        InvocationContext identity = InvocationContext.current();
        String tenantId = identity == null ? null : identity.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        List<String> candidates = new ArrayList<>();
        if (identity.userId() != null && !identity.userId().isBlank()) {
            candidates.add("user:" + identity.userId());
        }
        if (identity.appId() != null && !identity.appId().isBlank()) {
            candidates.add("app:" + identity.appId());
        }
        candidates.add(SCOPE_DEFAULT);
        for (String scope : candidates) {
            try {
                CallerPolicy policy = configCenter.getCallerPolicy(tenantId, scope).orElse(null);
                if (policy != null) {
                    return policy;
                }
            } catch (Exception e) {
                log.warn("调用者策略镜像读取失败，fail-open 跳过调用者门：tenant={} scope={}",
                        tenantId, scope, e);
                return null;
            }
        }
        return null;
    }

    /** 单调用判定：deny 命中或 allow 未覆盖即拒；匹配异常 fail-closed。 */
    private String evaluate(CallerPolicy policy, ToolInvocation invocation) {
        try {
            for (CallerPolicyRule rule : policy.deny()) {
                if (ruleMatches(rule, invocation)) {
                    return rule.ruleContent() == null
                            ? "tool '%s' is in the deny list".formatted(invocation.toolName())
                            : "parameters violate deny rule for tool '%s'".formatted(invocation.toolName());
                }
            }
            if (!policy.allow().isEmpty()) {
                boolean covered = policy.allow().stream().anyMatch(rule -> ruleMatches(rule, invocation));
                if (!covered) {
                    return "tool '%s' is not in the allow list".formatted(invocation.toolName());
                }
            }
            return null;
        } catch (Exception e) {
            log.warn("调用者策略匹配异常，fail-closed 拒绝该调用：tool={}", invocation.toolName(), e);
            return "caller policy evaluation failed: " + e.getMessage();
        }
    }

    /** 工具名精确相等 + 参数规则按工具原生 matchRule；非 ToolBase 工具的参数规则按不匹配处理（fail-open）。 */
    private boolean ruleMatches(CallerPolicyRule rule, ToolInvocation invocation) {
        if (!rule.toolName().equals(invocation.toolName())) {
            return false;
        }
        if (rule.ruleContent() == null) {
            return true;
        }
        AgentTool tool = invocation.tool();
        return tool instanceof ToolBase toolBase
                && toolBase.matchRule(rule.ruleContent(), invocation.input());
    }

    private static String reasonMessage(String reason) {
        return reason == null || reason.isBlank() ? "" : " (" + reason + ")";
    }
}
