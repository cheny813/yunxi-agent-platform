package io.yunxi.observability;

import java.time.Instant;
import java.util.Map;

/**
 * 可观测平面。由横切中间件链（如工具调用鉴权、画像演进）发出的结构化审计事件。不携带任何推理语义。
 *
 * <p>{@code tenantId} 由 sink 出口从统一身份上下文注入，业务写入点不填写。</p>
 *
 * @param type     事件类型标识（如 agent.invoke / credential.auth_rejected）
 * @param actor    行为主体标识
 * @param tenantId 归属租户；便捷构造传空串，由 TenantEnrichingAuditSink 出口补齐
 * @param at       事件时间
 * @param payload  结构化附加字段
 */
public record AuditEvent(String type, String actor, String tenantId, Instant at, Map<String, Object> payload) {

    /** 业务写入点使用的构造：租户留空，由 {@code AuditSink} 出口统一解析身份并补齐。 */
    public AuditEvent(String type, String actor, Instant at, Map<String, Object> payload) {
        this(type, actor, "", at, payload);
    }
}
