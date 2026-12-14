package io.yunxi.runtime.rule;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentRule;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import reactor.core.publisher.Mono;

/**
 * 工作区规则提示词中间件：经框架原生 {@code onSystemPrompt} 变换点注入当前租户的启用规则。
 *
 * <p>每次请求都从 ConfigCenter 重新读取规则，不缓存规则正文，因此管理端禁用或删除后下一次请求即生效。
 * 只读取 TenantContext 中的当前租户，规则按租户隔离。
 */
public class AgentRulePromptMiddleware implements MiddlewareBase {

    /** 规则真相源。 */
    private final ConfigCenter configCenter;

    /** 构造期注入 ConfigCenter；不持有规则副本。 */
    public AgentRulePromptMiddleware(ConfigCenter configCenter) {
        this.configCenter = java.util.Objects.requireNonNull(configCenter, "configCenter");
    }

    /** 变换点层级：位于协议提示词之后、审计之前。 */
    @Override
    public int order() {
        return 18;
    }

    /** 只参与系统提示词变换，不介入推理、工具或事件流。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_SYSTEM_PROMPT);
    }

    /** 把当前租户启用的 ALWAYS 规则追加到系统提示词；无规则时原样返回。 */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        String tenant = TenantContext.current();
        if (tenant == null || tenant.isBlank()) {
            return Mono.just(currentPrompt);
        }
        List<String> bodies = configCenter.listAgentRules(tenant).stream()
                .filter(rule -> rule.type() == AgentRule.RuleType.ALWAYS && rule.enabled())
                .sorted(Comparator.comparing(AgentRule::name))
                .map(AgentRule::content)
                .toList();
        if (bodies.isEmpty()) {
            return Mono.just(currentPrompt);
        }
        String block = "## 工作区规则\n\n" + String.join("\n\n", bodies);
        if (currentPrompt == null || currentPrompt.isBlank()) {
            return Mono.just(block);
        }
        return Mono.just(currentPrompt + "\n\n" + block);
    }
}
