package io.yunxi.app.diagnosis;

/** 诊断快照持久化行：只存诊断结论快照与缓存键，原始事实仍以 yunxi_trace 为准。 */
public record DiagnosisStoreRow(
        String traceId,
        String tenantId,
        String mode,
        String resultJson,
        String modelId,
        long inputTokens,
        long outputTokens,
        long costMicros,
        String traceHash,
        String operator,
        String createdAt) {
}
