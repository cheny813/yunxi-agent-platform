package io.yunxi.app.diagnosis;

import java.util.List;

/** 一次轨迹 AI 诊断结果快照（LLM 辅助或纯规则模式）。 */
public record DiagnosisResult(
        String traceId,
        String tenantId,
        String mode,
        boolean cached,
        String fallbackReason,
        String problemLocation,
        String summary,
        String rootCause,
        double confidence,
        List<String> evidenceSpanIds,
        List<RuleItem> ruleFindings,
        List<SolutionItem> solutions,
        String modelId,
        long inputTokens,
        long outputTokens,
        long costMicros,
        String createdAt) {

    public DiagnosisResult {
        mode = mode == null ? "RULE_ONLY" : mode;
        fallbackReason = fallbackReason == null ? "" : fallbackReason;
        problemLocation = problemLocation == null ? "UNKNOWN" : problemLocation;
        summary = summary == null ? "" : summary;
        rootCause = rootCause == null ? "" : rootCause;
        evidenceSpanIds = evidenceSpanIds == null ? List.of() : List.copyOf(evidenceSpanIds);
        ruleFindings = ruleFindings == null ? List.of() : List.copyOf(ruleFindings);
        solutions = solutions == null ? List.of() : List.copyOf(solutions);
        modelId = modelId == null ? "" : modelId;
        createdAt = createdAt == null ? "" : createdAt;
    }

    public DiagnosisResult withCached(boolean value) {
        return new DiagnosisResult(traceId, tenantId, mode, value, fallbackReason, problemLocation,
                summary, rootCause, confidence, evidenceSpanIds, ruleFindings, solutions, modelId,
                inputTokens, outputTokens, costMicros, createdAt);
    }

    /** 规则命中的结构化条目（不含建议步骤，建议见 solutions）。 */
    public record RuleItem(String code, String finding, List<String> evidenceSpanIds) {
        public RuleItem {
            evidenceSpanIds = evidenceSpanIds == null ? List.of() : List.copyOf(evidenceSpanIds);
        }
    }

    /** 解决方案条目：actionType 仅允许 NAVIGATE / MANUAL / CHECK，targetRoute 为已白名单校验的管理路由。 */
    public record SolutionItem(String title, String detail, String actionType, String targetRoute,
            String riskLevel, List<String> steps) {
        public SolutionItem {
            title = title == null ? "" : title;
            detail = detail == null ? "" : detail;
            actionType = actionType == null ? "MANUAL" : actionType;
            targetRoute = targetRoute == null ? "" : targetRoute;
            riskLevel = riskLevel == null ? "LOW" : riskLevel;
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }
}
