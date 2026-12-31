package io.yunxi.app.billing;

/** 受治理模型直调结果：聚合文本、实际 token 用量、同源结算成本、落账归因与链路标识。 */
public record GovernedModelResult(
        String text,
        long inputTokens,
        long outputTokens,
        boolean usageAvailable,
        String modelId,
        long costMicros,
        String traceId,
        String replyId,
        long durationMs,
        UsageAttribution attribution) {
}
