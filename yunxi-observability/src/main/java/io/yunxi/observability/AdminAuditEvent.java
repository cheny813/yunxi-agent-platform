package io.yunxi.observability;

import java.time.Instant;
import java.util.Map;

/**
 * 控制面管理操作审计事件（与运行时 {@link AuditEvent} 分离：管理操作带租户与目标，且不参与推理链）。
 *
 * @param at       事件时间
 * @param operator 操作者（管理主体名或 JWT sub）
 * @param tenantId 归属租户
 * @param action   动作标识（如 application.register / credential.rotate）
 * @param target   目标对象标识（appId / keyId / agentId）
 * @param outcome  结果（SUCCESS / DENIED / FAILURE）
 * @param payload  附加结构化字段（不含密钥明文）
 */
public record AdminAuditEvent(Instant at, String operator, String tenantId, String action,
        String target, String outcome, Map<String, Object> payload) {

    /** 防御性不可变拷贝，避免调用方事后篡改 payload。 */
    public AdminAuditEvent {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
