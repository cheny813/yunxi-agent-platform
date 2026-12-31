package io.yunxi.definition;

/** AI 场景成本归因策略覆盖（ConfigCenter 持久化）：按场景码覆盖成本承担者、计费模式与触发者类型。 */
public record AiScenePolicy(
        /** 场景码（ConfigCenter 条目键）。 */
        String sceneCode,
        /** 成本承担主体类型。 */
        CostBearerType costBearerType,
        /** 计费模式。 */
        ChargeMode chargeMode,
        /** 触发者类型覆盖；null 表示沿用默认或上下文推导。 */
        ActorType actorType) {

    public AiScenePolicy {
        if (!AiScenes.isValidFormat(sceneCode)) {
            throw new IllegalArgumentException("invalid sceneCode: " + sceneCode);
        }
        if (costBearerType == null || chargeMode == null) {
            throw new IllegalArgumentException("costBearerType and chargeMode must not be null");
        }
    }

    /** ConfigCenter 条目键。 */
    public String itemId() {
        return sceneCode;
    }
}
