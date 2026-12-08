package io.yunxi.definition;

/**
 * 调用者策略单条规则：约束某调用者对某工具的使用。
 *
 * @param toolName    工具逻辑名（与定义门 allowedTools 同源命名）
 * @param ruleContent 参数级规则，语义为工具原生 {@code ToolBase.matchRule}；null = 不限参数，
 *                    仅按工具名匹配。工具未实现 matchRule（非 ToolBase 或未覆写）时，
 *                    非 null 规则视为「无法判定」按不匹配处理（fail-open，能力缺口登记于设计）
 * @param dataScope   数据级范围提示（行/字段过滤归工具自行执行，平台仅透传语义，不作强制）
 */
public record CallerPolicyRule(String toolName, String ruleContent, String dataScope) {

    /** 归一化：toolName 空值置空串，ruleContent / dataScope 空值保留 null（表示不限）。 */
    public CallerPolicyRule {
        toolName = toolName == null ? "" : toolName.trim();
        ruleContent = ruleContent == null ? null : ruleContent.trim();
        dataScope = dataScope == null ? null : dataScope.trim();
    }
}
