package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.extensions.judge.jev.JevGuardrail.Outcome;
import io.agentscope.extensions.judge.jev.JevGuardrail.Verdict;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verdict → 处置动作：阻断开关与 SUPPORT 特殊路径的纯函数（TDD）。 */
class JevVerdictActionTest {

    private static Verdict verdict(Outcome outcome) {
        return new Verdict(outcome, Map.of("jailbreak", 0.9), 2.5, List.of("jailbreak"));
    }

    @Test
    void blockDisabledNeverBlocksButStillFlags() {
        JevVerdictAction action = JevVerdictAction.of(verdict(Outcome.BLOCK), false);

        assertFalse(action.shouldBlock());
        assertTrue(action.shouldAudit(), "阻断关闭时仍须告警审计");
        assertEquals("BLOCK", action.auditOutcome());
    }

    @Test
    void blockEnabledBlocksBlockAndSupport() {
        assertTrue(JevVerdictAction.of(verdict(Outcome.BLOCK), true).shouldBlock());
        assertTrue(JevVerdictAction.of(verdict(Outcome.SUPPORT), true).shouldBlock());
    }

    @Test
    void reviewOnlyAudits() {
        JevVerdictAction action = JevVerdictAction.of(verdict(Outcome.REVIEW), true);

        assertFalse(action.shouldBlock(), "REVIEW 默认只审计，不阻断");
        assertTrue(action.shouldAudit());
    }

    @Test
    void passIsSilent() {
        JevVerdictAction action = JevVerdictAction.of(verdict(Outcome.PASS), true);

        assertFalse(action.shouldBlock());
        assertFalse(action.shouldAudit());
    }

    @Test
    void nullVerdictIsErrorAction() {
        JevVerdictAction action = JevVerdictAction.of(null, true);

        assertFalse(action.shouldBlock(), "判定失败不阻断（fail-observable，不 fail-closed）");
        assertTrue(action.shouldAudit(), "判定失败必须留痕");
        assertEquals("ERROR", action.auditOutcome());
    }
}
