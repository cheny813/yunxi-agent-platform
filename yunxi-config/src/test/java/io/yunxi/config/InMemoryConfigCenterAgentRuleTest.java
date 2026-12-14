package io.yunxi.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.definition.AgentRule;
import org.junit.jupiter.api.Test;

/** 规则配置的读写契约：按租户隔离、按名称覆盖、删除只影响目标租户。 */
class InMemoryConfigCenterAgentRuleTest {

    @Test
    void rulesAreTenantScopedReplaceableAndRemovable() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerAgentRule(rule("t1", "always-a", AgentRule.RuleType.ALWAYS, true, "body-a"));
        configCenter.registerAgentRule(rule("t2", "always-a", AgentRule.RuleType.ALWAYS, true, "body-t2"));
        configCenter.registerAgentRule(rule("t1", "manual-a", AgentRule.RuleType.MANUAL, false, "manual"));

        assertThat(configCenter.listAgentRules("t1"))
                .extracting(AgentRule::name)
                .containsExactlyInAnyOrder("always-a", "manual-a");
        assertThat(configCenter.listAgentRules("t2"))
                .extracting(AgentRule::name)
                .containsExactly("always-a");

        configCenter.registerAgentRule(rule("t1", "always-a", AgentRule.RuleType.ALWAYS, true, "body-updated"));
        assertThat(configCenter.findAgentRule("t1", "always-a").orElseThrow().content())
                .isEqualTo("body-updated");
        assertThat(configCenter.findAgentRule("t2", "always-a").orElseThrow().content())
                .isEqualTo("body-t2");

        configCenter.removeAgentRule("t1", "always-a");
        assertThat(configCenter.findAgentRule("t1", "always-a")).isEmpty();
        assertThat(configCenter.findAgentRule("t2", "always-a")).isPresent();
    }

    private static AgentRule rule(String tenantId, String name, AgentRule.RuleType type,
            boolean enabled, String content) {
        return new AgentRule(tenantId, name, type, "desc", enabled, content, "2026-12-12T00:00:00Z");
    }
}
