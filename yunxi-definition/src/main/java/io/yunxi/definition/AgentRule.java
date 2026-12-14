package io.yunxi.definition;

import java.time.Instant;

/**
 * 租户级工作区规则（ConfigCenter kind {@code agent_rule}）。
 *
 * <p>ALWAYS 规则在每次 Agent 请求生成系统提示词时读取；ON_DEMAND / MANUAL 仅登记，
 * 不参与自动注入。规则按租户保存，条目键为 {@code tenantId:name}。
 */
public record AgentRule(
        /** 规则归属租户。 */
        String tenantId,
        /** 规则名称（租户内唯一）。 */
        String name,
        /** 规则类型。 */
        RuleType type,
        /** 管理端展示用描述。 */
        String description,
        /** 是否启用；仅启用的 ALWAYS 规则会被注入。 */
        boolean enabled,
        /** 规则正文。 */
        String content,
        /** 最近更新时间（ISO-8601）。 */
        String updatedAt) {

    /** 规则类型：只有 ALWAYS 自动进入系统提示词。 */
    public enum RuleType {
        ALWAYS,
        ON_DEMAND,
        MANUAL;

        /** 宽松解析管理端传入的类型名；空白或未知值抛 IllegalArgumentException。 */
        public static RuleType parse(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("规则类型必填");
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知规则类型: " + value, e);
            }
        }
    }

    /** 构造校验：租户与名称不得空白或含冒号（避免复合键碰撞），类型与正文必填。 */
    public AgentRule {
        if (tenantId == null || tenantId.isBlank() || tenantId.contains(":")) {
            throw new IllegalArgumentException("tenantId 不得空白或包含冒号");
        }
        if (name == null || name.isBlank() || name.contains(":")) {
            throw new IllegalArgumentException("规则名不得空白或包含冒号");
        }
        if (type == null) {
            throw new IllegalArgumentException("规则类型必填");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("规则正文必填");
        }
        description = description == null ? "" : description.trim();
        updatedAt = updatedAt == null || updatedAt.isBlank() ? Instant.now().toString() : updatedAt;
    }

    /** ConfigCenter 条目键（kind 内唯一）。 */
    public String itemId() {
        return tenantId + ":" + name;
    }
}
