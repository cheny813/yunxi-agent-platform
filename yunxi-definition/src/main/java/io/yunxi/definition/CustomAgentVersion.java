package io.yunxi.definition;

/** 自定义 Agent 的不可变发布/回滚版本行（只追加，不覆盖）。 */
public record CustomAgentVersion(
        /** 所属自定义 Agent。 */
        String agentId,
        /** 版本号，从 1 开始。 */
        int version,
        /** 该版本完整定义。 */
        AgentSpec spec,
        /** 写入时状态，恒为 PUBLISHED。 */
        CustomAgentDefinition.Status status,
        /** 操作者。 */
        String operator,
        /** 写入时间（ISO-8601）。 */
        String createdAt,
        /** 操作备注。 */
        String note,
        /** 该版本的原始 YAML 文本（含注释与排版）；null 表示历史数据。 */
        String rawYaml) {

    /** 构造校验：agentId 与 spec 必填，版本号为正。 */
    public CustomAgentVersion {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId 必填");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version 必须为正整数");
        }
        if (spec == null) {
            throw new IllegalArgumentException("spec 必填");
        }
    }

    /** ConfigCenter 条目键。 */
    public String itemId() {
        return agentId + ":v" + version;
    }
}
