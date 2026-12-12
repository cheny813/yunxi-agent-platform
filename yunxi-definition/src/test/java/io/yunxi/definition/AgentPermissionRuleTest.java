package io.yunxi.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 长期权限规则记录的构造契约：寻址与行为字段必填、参数级 ruleContent 入口拒绝（v1 仅工具级）、
 * 等价性键与 ConfigCenter 条目寻址键的形状。写入端（respond 沉淀 / 复核面撤销）依赖这些约束
 * 保证账本数据合法。
 */
class AgentPermissionRuleTest {

    private AgentPermissionRule rule(String toolName, String ruleContent) {
        return new AgentPermissionRule("tenant-a", "agent-1", toolName,
                PermissionRuleBehavior.ALLOW, ruleContent, "2026-12-11T00:00:00Z", "admin");
    }

    @Test
    void rejectsBlankAddressingAndBehaviorFields() {
        assertThrows(NullPointerException.class,
                () -> new AgentPermissionRule(null, "agent-1", "shell",
                        PermissionRuleBehavior.ALLOW, null, "t", "admin"));
        assertThrows(NullPointerException.class,
                () -> new AgentPermissionRule("tenant-a", null, "shell",
                        PermissionRuleBehavior.ALLOW, null, "t", "admin"));
        assertThrows(IllegalArgumentException.class,
                () -> new AgentPermissionRule("tenant-a", "agent-1", " ",
                        PermissionRuleBehavior.ALLOW, null, "t", "admin"));
        assertThrows(NullPointerException.class,
                () -> new AgentPermissionRule("tenant-a", "agent-1", "shell", null, null, "t", "admin"),
                "behavior 必填");
    }

    @Test
    void rejectsParameterLevelRuleContent() {
        // v1 仅工具级规则；参数级授权由调用者策略承载，入口层拒绝非空 ruleContent。
        assertThrows(IllegalArgumentException.class, () -> rule("shell", "arg=value"));
        assertThrows(IllegalArgumentException.class, () -> rule("shell", " "));
    }

    @Test
    void dedupeKeyTreatsNullContentAsEmpty() {
        assertEquals("shell||ALLOW", rule("shell", null).dedupeKey());
    }

    @Test
    void rulesetDefaultsEmptyRulesAndValidatesAddressing() {
        AgentPermissionRuleset ruleset =
                new AgentPermissionRuleset("agent-1", null, "2026-12-11T00:00:00Z");
        assertEquals(List.of(), ruleset.rules(), "rules 允许空集（无账本规则）");
        assertEquals("agent-1", ruleset.itemId(), "条目寻址键 = agentId");
        assertThrows(IllegalArgumentException.class,
                () -> new AgentPermissionRuleset(" ", List.of(), "2026-12-11T00:00:00Z"));
        assertThrows(NullPointerException.class,
                () -> new AgentPermissionRuleset("agent-1", List.of(), null));
    }
}
