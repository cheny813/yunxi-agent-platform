package io.yunxi.definition;

/** 直调模型场景预算配置（ConfigCenter 持久化）：平台预算桶或场景级附加预算桶。金额单位为微元。 */
public record AiBudgetConfig(
        /** 预算唯一键（与场景、成本承担类型和作用域一致）。 */
        String budgetKey,
        /** 场景码。 */
        String sceneCode,
        /** 成本承担主体类型。 */
        CostBearerType costBearerType,
        /** 作用域租户 ID（ORG 桶含 tenantId 防跨租户同名机构串桶）。 */
        String tenantId,
        /** 成本承担主体 ID（ORG 场景须含在 costBearerId/budgetKey 中，ORG 的 orgId 经 costBearerId 传入）。 */
        String costBearerId,
        /** 每日 token 软限额；null 表示不限。 */
        Long dailyTokenLimit,
        /** 每日金额强限额（微元，预留-结算）；null 表示不限。 */
        Long dailyCostLimitMicros,
        /** 单次预留金额（微元）；null 表示使用默认预留。 */
        Long dailyCostReserveMicros) {

    public AiBudgetConfig {
        if (budgetKey == null || budgetKey.isBlank()) {
            throw new IllegalArgumentException("budgetKey must not be blank");
        }
        if (!AiScenes.isValidFormat(sceneCode)) {
            throw new IllegalArgumentException("invalid sceneCode: " + sceneCode);
        }
        if (costBearerType == null || tenantId == null || tenantId.isBlank()
                || costBearerId == null || costBearerId.isBlank()) {
            throw new IllegalArgumentException("costBearerType, tenantId and costBearerId must not be blank");
        }
        if (dailyTokenLimit != null && dailyTokenLimit < 0
                || dailyCostLimitMicros != null && dailyCostLimitMicros < 0
                || dailyCostReserveMicros != null && dailyCostReserveMicros <= 0) {
            throw new IllegalArgumentException("budget limits must be non-negative (reserve > 0)");
        }
    }

    /** 构造某作用域的标准预算键（ORG 键强制包含 tenantId）。 */
    public static String canonicalKey(String sceneCode, CostBearerType costBearerType,
            String tenantId, String costBearerId) {
        if (!AiScenes.isValidFormat(sceneCode) || costBearerType == null) {
            throw new IllegalArgumentException("invalid sceneCode or costBearerType");
        }
        return switch (costBearerType) {
            case PLATFORM -> sceneCode + ":PLATFORM:platform";
            case TENANT -> sceneCode + ":TENANT:" + requireText(tenantId, "tenantId");
            case ORG -> sceneCode + ":ORG:" + requireText(tenantId, "tenantId")
                    + ":" + requireText(costBearerId, "costBearerId");
        };
    }

    /** ConfigCenter 条目键。 */
    public String itemId() {
        return budgetKey;
    }

    /** 是否至少配置一项限额。 */
    public boolean hasAnyLimit() {
        return dailyTokenLimit != null || dailyCostLimitMicros != null;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
