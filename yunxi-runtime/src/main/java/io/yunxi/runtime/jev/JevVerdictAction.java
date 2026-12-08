package io.yunxi.runtime.jev;

import io.agentscope.extensions.judge.jev.JevGuardrail.Outcome;
import io.agentscope.extensions.judge.jev.JevGuardrail.Verdict;

/**
 * 框架判定结果到运行时处置动作的唯一映射点。
 *
 * <p>策略：BLOCK / SUPPORT 在阻断开关打开时拒绝请求；REVIEW 只审计不阻断（除非框架已升级为 BLOCK）；
 * PASS 静默；判定异常（null verdict）记 ERROR 但不阻断——保持 fail-observable，
 * 避免 judge 模型抖动时误杀真实请求（开关控制的保守口径）。
 *
 * @param shouldBlock   是否拒绝本次调用
 * @param shouldAudit   是否写安全审计（含 ERROR）
 * @param auditOutcome  审计事件里的结果标签
 */
public record JevVerdictAction(boolean shouldBlock, boolean shouldAudit, String auditOutcome) {

    /** 通过：不阻断、不审计。 */
    private static final JevVerdictAction PASS = new JevVerdictAction(false, false, "PASS");
    /** 判定异常：记 ERROR 审计但不阻断（fail-observable）。 */
    private static final JevVerdictAction ERROR = new JevVerdictAction(false, true, "ERROR");

    /** 按阻断开关把 Verdict 映射为处置动作。 */
    public static JevVerdictAction of(Verdict verdict, boolean blockEnabled) {
        if (verdict == null) {
            return ERROR;
        }
        Outcome outcome = verdict.outcome();
        if (outcome == Outcome.PASS) {
            return PASS;
        }
        if (outcome == null) {
            return ERROR;
        }
        boolean block = blockEnabled && (outcome == Outcome.BLOCK || outcome == Outcome.SUPPORT);
        return new JevVerdictAction(block, true, outcome.name());
    }
}
