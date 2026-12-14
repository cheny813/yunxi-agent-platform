package io.yunxi.definition;

/**
 * 自定义 Agent 的存储形态（head 行）：完整 {@link AgentSpec} + 管理元数据。
 *
 * <p>与发布包定义物理隔离，agentId 强制使用 {@code custom.<tenantId>.<localName>} 命名空间。
 * 只有 PUBLISHED 状态进入 Agent 装配；DRAFT 保留编辑内容但不参与运行时。
 */
public record CustomAgentDefinition(
        /** 自定义 Agent 唯一 id：custom.&lt;tenantId&gt;.&lt;localName&gt;。 */
        String agentId,
        /** 定义本体，身份 id 与 agentId 一致。 */
        AgentSpec spec,
        /** 生命周期状态。 */
        Status status,
        /** 所属租户。 */
        String tenantId,
        /** 最近发布（或回滚写入）的版本号；草稿沿用上次发布版本。 */
        int version,
        /** 创建者。 */
        String createdBy,
        /** 创建时间（ISO-8601）。 */
        String createdAt,
        /** 最近更新时间（ISO-8601）。 */
        String updatedAt,
        /** 保存时的原始 YAML 文本（含注释与排版）；null 表示历史数据，管理端回填回退 spec 序列化。 */
        String rawYaml) {

    /** 生命周期状态。 */
    public enum Status {
        DRAFT,
        PUBLISHED
    }

    /** 自定义 Agent 命名空间前缀，点号满足框架 agentId 字符集。 */
    public static final String CUSTOM_PREFIX = "custom.";

    /** 构造自定义 Agent agentId。 */
    public static String customAgentId(String tenantId, String localName) {
        return CUSTOM_PREFIX + tenantId + "." + localName;
    }

    /** 判断 agentId 是否属于自定义命名空间。 */
    public static boolean isCustomAgentId(String agentId) {
        if (agentId == null || !agentId.startsWith(CUSTOM_PREFIX)) {
            return false;
        }
        String rest = agentId.substring(CUSTOM_PREFIX.length());
        return rest.indexOf('.') > 0;
    }

    /** 从自定义命名空间 agentId 反解租户；非自定义 id 抛出。 */
    public static String tenantIdOf(String agentId) {
        if (!isCustomAgentId(agentId)) {
            throw new IllegalArgumentException("非自定义 Agent agentId: " + agentId);
        }
        String rest = agentId.substring(CUSTOM_PREFIX.length());
        return rest.substring(0, rest.indexOf('.'));
    }

    /** 构造校验：agentId、租户与 spec 必填。 */
    public CustomAgentDefinition {
        if (agentId == null || agentId.isBlank() || !isCustomAgentId(agentId)) {
            throw new IllegalArgumentException("自定义 Agent agentId 命名空间不合法: " + agentId);
        }
        if (tenantId == null || tenantId.isBlank() || !tenantIdOf(agentId).equals(tenantId)) {
            throw new IllegalArgumentException("tenantId 与自定义 Agent agentId 命名空间不一致");
        }
        if (spec == null) {
            throw new IllegalArgumentException("spec 必填");
        }
        if (status == null) {
            throw new IllegalArgumentException("status 必填");
        }
    }
}
