package io.yunxi.runtime.jev;

import io.yunxi.observability.AuditEvent;
import java.time.Instant;
import java.util.Map;

/**
 * `yunxi_jev_decision` 的一行不可变映射：审计事件 payload → 结构化决策字段。
 *
 * <p>只承载脱敏摘要，不携带用户提问/回复原文。reason 由 hazard/metric id + 判定结果拼成，
 * 保证 TraceStore TTL 过期后管理面仍能解释"哪条规则、什么结果"。
 *
 * @param traceId       关联轨迹
 * @param tenantId      租户
 * @param appId         应用
 * @param userId        用户
 * @param agentId       被评测 Agent 定义 ID（payload.agent_id，无则 null）
 * @param agentVersion  被评测 Agent 版本（payload.agent_version，无则 null）
 * @param stage         INPUT_GUARD / OUTPUT_GUARD / TRACE_EVAL
 * @param decision      PASS / REVIEW / BLOCK / SUPPORT / EVAL_FAIL
 * @param hazardOrMetric 触发的规则 id（逗号分隔）
 * @param scoresJson    分数 JSON 字符串
 * @param reason        脱敏摘要
 * @param judgeModel    判定模型 id
 * @param latencyMs     判定耗时
 * @param createdAt     事件时间
 */
public record JevDecisionRow(
        String traceId,
        String tenantId,
        String appId,
        String userId,
        String agentId,
        String agentVersion,
        String stage,
        String decision,
        String hazardOrMetric,
        String scoresJson,
        String reason,
        String judgeModel,
        Long latencyMs,
        Instant createdAt) {

    /** 从审计事件映射；hazardOrMetric / scoresJson 由落库方从 payload 提取后传入。 */
    public static JevDecisionRow from(AuditEvent event, String hazardOrMetric, String scoresJson) {
        Map<String, Object> payload = event.payload() == null ? Map.of() : event.payload();
        boolean traceEval = "jev_trace_eval".equals(event.type());
        String stage = traceEval
                ? "TRACE_EVAL"
                : "output".equals(String.valueOf(payload.get("phase"))) ? "OUTPUT_GUARD" : "INPUT_GUARD";
        String decision;
        if (traceEval) {
            decision = Boolean.TRUE.equals(payload.get("passed")) ? "PASS" : "EVAL_FAIL";
        } else {
            Object outcome = payload.get("outcome");
            decision = outcome == null ? "PASS" : String.valueOf(outcome);
        }
        String ids = hazardOrMetric == null || hazardOrMetric.isBlank()
                ? text(payload.get("hazard_or_metric"))
                : hazardOrMetric;
        String reason = buildReason(stage, decision, ids);
        Object latency = payload.get("latency_ms");
        return new JevDecisionRow(
                text(payload.get("trace")),
                text(payload.get("tenant")),
                text(payload.get("app")),
                event.actor(),
                text(payload.get("agent_id")),
                text(payload.get("agent_version")),
                stage,
                decision,
                ids,
                scoresJson == null ? "{}" : scoresJson,
                reason,
                text(payload.get("model")),
                latency instanceof Number n ? n.longValue() : null,
                event.at() == null ? Instant.now() : event.at());
    }

    /** 拼装脱敏原因摘要：stage:decision 后可选附加 [规则 id]。 */
    private static String buildReason(String stage, String decision, String ids) {
        StringBuilder builder = new StringBuilder(stage).append(':').append(decision);
        if (ids != null && !ids.isBlank()) {
            builder.append(" [").append(ids).append(']');
        }
        return builder.toString();
    }

    /** 把 payload 值安全转字符串：null 或空集合返回 null，其余取 String.valueOf。 */
    private static String text(Object value) {
        return value == null || value instanceof java.util.Collection<?> c && c.isEmpty()
                ? null
                : String.valueOf(value);
    }
}
