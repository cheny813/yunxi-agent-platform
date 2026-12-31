package io.yunxi.app.admin;

import java.util.List;
import java.util.Map;

/** 浏览器 span 批量上报请求体：tenantId 字段供 AdminDataScopeAspect 提取租户校验（可空表示平台运维域）。 */
public record BrowserSpanBatchRequest(String tenantId, List<BrowserSpanDto> spans) {

    /** 单个浏览器 span 上报结构（未知 JSON 字段不进入此强类型契约）。 */
    public record BrowserSpanDto(
            String traceId,
            String name,
            String spanId,
            String parentSpanId,
            String status,
            String statusDescription,
            Long startEpochNanos,
            Long endEpochNanos,
            String instrumentation,
            String source,
            Map<String, Object> attributes,
            List<Map<String, Object>> events) {
    }
}
