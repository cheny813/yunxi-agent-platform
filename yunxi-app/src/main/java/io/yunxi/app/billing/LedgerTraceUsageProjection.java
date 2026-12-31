package io.yunxi.app.billing;

/** 按 traceId 关联的账本只读投影：只含模型与 token 计数，不携带请求预览正文。 */
public record LedgerTraceUsageProjection(String modelId, long inputTokens, long outputTokens) {

    public LedgerTraceUsageProjection {
        modelId = modelId == null ? "" : modelId;
    }
}
