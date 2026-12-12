package io.yunxi.observability;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 可观测平面。单条 Agent 轨迹（一次用户轮次）。运行时推理循环只通过 TraceStore 产出它们；绝不读取或修改（存储从热路径中剥离）。
 *
 * <p>{@code tenantId} 为预留维度：{@link TraceStore} 出口只做序列化与索引，不改写该字段。</p>
 *
 * @param traceId   轨迹唯一标识
 * @param userId    用户标识
 * @param tenantId  租户维度（预留，便捷构造置空字符串；出口不改写）
 * @param sessionId 会话标识
 * @param createdAt 轨迹创建时间（JDBC 存储落为定宽 ISO-8601 字符串列，字典序与时间序一致）
 * @param spans     轨迹跨度列表，每个 span 为一个结构化字段 Map
 */
public record TraceRecord(
        String traceId,
        String userId,
        String tenantId,
        String sessionId,
        Instant createdAt,
        List<Map<String, Object>> spans) {
}
