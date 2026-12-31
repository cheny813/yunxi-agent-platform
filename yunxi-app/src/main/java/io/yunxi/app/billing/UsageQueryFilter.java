package io.yunxi.app.billing;

/**
 * 用量账本查询过滤条件（MyBatis XML 参数对象，字段均为字符串以简化动态条件比较）。
 *
 * <p>{@code tenantId} 在按租户查询时必填非空；平台跨业务租户成本汇总查询允许为空（表示不加 tenant_id 条件）。
 * 其余可选过滤字段空串或 null 均表示不过滤。</p>
 */
public record UsageQueryFilter(
        String tenantId,
        String orgId,
        String regionId,
        String modelId,
        String from,
        String to,
        String sceneCode,
        String costBearerType,
        String costBearerId,
        String chargeMode) {

    public UsageQueryFilter {
        orgId = emptyIfNull(orgId);
        regionId = emptyIfNull(regionId);
        modelId = emptyIfNull(modelId);
        sceneCode = emptyIfNull(sceneCode);
        costBearerType = emptyIfNull(costBearerType);
        costBearerId = emptyIfNull(costBearerId);
        chargeMode = emptyIfNull(chargeMode);
    }

    /** 按租户与账期构建基础过滤器（tenantId 可为 null 仅用于平台跨租户汇总）。 */
    public static UsageQueryFilter forTenant(String tenantId, String orgId, String regionId,
            String from, String to) {
        return new UsageQueryFilter(tenantId, orgId, regionId, "", from, to, "", "", "", "");
    }

    /** 追加模型过滤条件。 */
    public UsageQueryFilter withModelId(String modelId) {
        return new UsageQueryFilter(tenantId, orgId, regionId, modelId, from, to,
                sceneCode, costBearerType, costBearerId, chargeMode);
    }

    /** 追加计费模式过滤条件（CUSTOMER_BILLABLE 或 PLATFORM_ABSORBED）。 */
    public UsageQueryFilter withChargeMode(String chargeMode) {
        return new UsageQueryFilter(tenantId, orgId, regionId, modelId, from, to,
                sceneCode, costBearerType, costBearerId, chargeMode);
    }

    /** 追加场景与成本承担主体维度过滤条件。 */
    public UsageQueryFilter withDimensions(String sceneCode, String costBearerType, String costBearerId) {
        return new UsageQueryFilter(tenantId, orgId, regionId, modelId, from, to,
                sceneCode, costBearerType, costBearerId, chargeMode);
    }

    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }
}
