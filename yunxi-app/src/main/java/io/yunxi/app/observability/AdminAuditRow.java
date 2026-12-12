package io.yunxi.app.observability;

import io.yunxi.observability.AdminAuditEvent;

/** 审计行的持久化投影：Instant 转字符串、payload 转 JSON，供 Mapper 参数绑定。 */
public record AdminAuditRow(String eventAt, String operator, String tenantId, String action,
        String target, String outcome, String payloadJson) {

    /** 把审计事件与序列化后的 payload 转换为可落库的审计行；各 null 字段规整为空串，时刻用定宽格式（字典序=时间序）。 */
    public static AdminAuditRow from(AdminAuditEvent event, String payloadJson) {
        return new AdminAuditRow(
                io.yunxi.observability.IsoTimestamps.fixedWidth(event.at()),
                event.operator() == null ? "" : event.operator(),
                event.tenantId() == null ? "" : event.tenantId(),
                event.action() == null ? "" : event.action(),
                event.target() == null ? "" : event.target(),
                event.outcome() == null ? "" : event.outcome(),
                payloadJson);
    }
}
