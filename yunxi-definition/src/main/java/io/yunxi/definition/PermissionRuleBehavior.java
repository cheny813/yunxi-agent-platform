package io.yunxi.definition;

/**
 * HITL 长期规则的行为维度（定义层枚举，不携带框架类型）。
 *
 * <p>行为值由裁决方向推导：批准沉淀为 {@code ALLOW}（后续同类调用不再进入人工确认），
 * 拒绝沉淀为 {@code DENY}（后续同类调用直接拒绝）。不接受请求指定其他行为——框架权限引擎
 * 的 ASK / PASSTHROUGH 行为没有账本治理意义。合并进框架权限上下文时由
 * {@code PermissionTemplateResolver} 翻译为框架原生行为枚举。</p>
 */
public enum PermissionRuleBehavior {
    /** 放行：命中的工具调用不再进入 HITL 人工确认。 */
    ALLOW,
    /** 拒绝：命中的工具调用直接拒绝。 */
    DENY
}
