package io.yunxi.definition;

import java.util.List;
import java.util.Objects;

/**
 * 一个 Agent 的长期权限规则集（ConfigCenter kind {@code permission_rule} 按 agentId 一份条目）。
 *
 * <p>整体原子替换（upsert）：并发裁决写同一 Agent 时整份规则集最新胜出，避免逐条追加写丢。
 * 构建期由 {@code PermissionTemplateResolver} 经框架原生合并语义注入权限上下文。</p>
 */
public record AgentPermissionRuleset(
        /** 规则归属的 Agent（ConfigCenter 条目寻址键）。 */
        String agentId,
        /** 当前生效规则清单（不可变）。 */
        List<AgentPermissionRule> rules,
        /** 规则集最近更新时间（ISO-8601）。 */
        String updatedAt) {

    /** 构造校验：agentId 必填，rules 允许空集（空集等价于无账本规则）。 */
    public AgentPermissionRuleset {
        Objects.requireNonNull(agentId, "agentId must not be null");
        if (agentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
        rules = rules == null ? List.of() : List.copyOf(rules);
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    /** ConfigCenter 条目键（kind 内唯一：agentId）。 */
    public String itemId() {
        return agentId;
    }
}
