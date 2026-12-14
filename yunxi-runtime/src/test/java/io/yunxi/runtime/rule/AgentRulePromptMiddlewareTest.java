package io.yunxi.runtime.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.RuntimeContext;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentRule;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 规则提示词契约：只注入当前租户启用的 ALWAYS 规则，且每次请求重新读取真相源。 */
class AgentRulePromptMiddlewareTest {

    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AgentRulePromptMiddleware middleware = new AgentRulePromptMiddleware(configCenter);

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    void injectsOnlyEnabledAlwaysRulesForCurrentTenant() {
        when(configCenter.listAgentRules("t1")).thenReturn(List.of(
                rule("t1", "always-on", AgentRule.RuleType.ALWAYS, true, "RULE_ALWAYS_ON"),
                rule("t1", "always-off", AgentRule.RuleType.ALWAYS, false, "RULE_ALWAYS_OFF"),
                rule("t1", "on-demand", AgentRule.RuleType.ON_DEMAND, true, "RULE_ON_DEMAND"),
                rule("t1", "manual", AgentRule.RuleType.MANUAL, true, "RULE_MANUAL")));
        TenantContext.set("t1", TenantStatus.ACTIVE);

        String prompt = middleware.onSystemPrompt(null, RuntimeContext.empty(), "BASE").block();

        assertThat(prompt).contains("BASE", "RULE_ALWAYS_ON");
        assertThat(prompt).doesNotContain("RULE_ALWAYS_OFF", "RULE_ON_DEMAND", "RULE_MANUAL");
    }

    @Test
    void disabledRuleStopsAppearingOnNextRequest() {
        when(configCenter.listAgentRules("t1")).thenReturn(
                List.of(rule("t1", "a", AgentRule.RuleType.ALWAYS, false, "REMOVED_RULE")));
        TenantContext.set("t1", TenantStatus.ACTIVE);

        String prompt = middleware.onSystemPrompt(null, RuntimeContext.empty(), "BASE").block();

        assertThat(prompt).isEqualTo("BASE");
    }

    @Test
    void noTenantLeavesPromptUnchanged() {
        String prompt = middleware.onSystemPrompt(null, RuntimeContext.empty(), "BASE").block();

        assertThat(prompt).isEqualTo("BASE");
        verify(configCenter, never()).listAgentRules(anyString());
    }

    private static AgentRule rule(String tenantId, String name, AgentRule.RuleType type,
            boolean enabled, String content) {
        return new AgentRule(tenantId, name, type, "desc", enabled, content, "2026-12-12T00:00:00Z");
    }
}
