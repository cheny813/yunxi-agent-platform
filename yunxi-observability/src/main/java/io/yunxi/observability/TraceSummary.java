package io.yunxi.observability;

import java.time.Instant;

/**
 * 可观测平面。轨迹列表项投影：不含 spans 正文，仅携带 span 数量。
 *
 * <p>列表页只需要概要维度；spans 正文体积大，逐页反序列化会放大查询与传输成本，
 * 正文经 {@link TraceStore#read(String)} 按需单条获取。</p>
 *
 * @param traceId   轨迹唯一标识
 * @param userId    用户标识
 * @param tenantId  归属租户
 * @param sessionId 会话标识
 * @param createdAt 轨迹创建时间
 * @param spanCount 轨迹包含的 span 数量
 */
public record TraceSummary(
        String traceId,
        String userId,
        String tenantId,
        String sessionId,
        Instant createdAt,
        int spanCount) {
}
