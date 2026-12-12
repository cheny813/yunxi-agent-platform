package io.yunxi.definition;

import java.util.Objects;

/**
 * HITL 长期权限规则（裁决沉淀的单条条目，ConfigCenter kind {@code permission_rule} 持久化）。
 *
 * <p>管理员在裁决 HITL 交互时选择"记住"，把单次批准 / 拒绝升级为该 Agent 的长期规则：
 * 后续同 (agentId, toolName) 的调用由权限引擎按规则行为直接放行 / 拒绝，不再进入人工确认。
 * 规则只作用于工具级（参数级授权由调用者策略承载）；规则的唯一真相源是 ConfigCenter，
 * 构建期合并进框架权限上下文，变更经热重建生效。</p>
 */
public record AgentPermissionRule(
        /** 归属租户（审计与投影维度；agentId 全局唯一，tenantId 不参与寻址）。 */
        String tenantId,
        /** 规则归属的 Agent。 */
        String agentId,
        /** 规则目标工具名（工具箱内已注册工具，写入端校验）。 */
        String toolName,
        /** 规则行为：由裁决方向推导（批准→ALLOW、拒绝→DENY）。 */
        PermissionRuleBehavior behavior,
        /** 工具级匹配内容；v1 恒 null（参数级授权由调用者策略承载）。 */
        String ruleContent,
        /** 规则创建时间（ISO-8601）。 */
        String createdAt,
        /** 操作者（管理端固定 admin）。 */
        String createdBy) {

    /** 构造校验：寻址与行为字段必填；ruleContent v1 恒 null（参数级授权由调用者策略承载），任何非 null 值拒绝。 */
    public AgentPermissionRule {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(agentId, "agentId must not be null");
        Objects.requireNonNull(toolName, "toolName must not be null");
        if (toolName.isBlank()) {
            throw new IllegalArgumentException("toolName must not be blank");
        }
        Objects.requireNonNull(behavior, "behavior must not be null");
        if (ruleContent != null) {
            throw new IllegalArgumentException("ruleContent is not supported yet (tool-level rules only)");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
    }

    /** 等价性键：同 (toolName, ruleContent, behavior) 视为同一条规则，重复沉淀不产生重复条目。 */
    public String dedupeKey() {
        return toolName + "|" + (ruleContent == null ? "" : ruleContent) + "|" + behavior.name();
    }
}
