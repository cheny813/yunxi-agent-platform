package io.yunxi.app.admin;

import java.util.List;

/** AI 用量成本汇总响应：区分客户可计费金额与平台自耗成本（金额单位微元）。 */
public record AiCostSummaryResponse(
        long customerBillableTokens,
        long customerBillableCostMicros,
        long platformAbsorbedTokens,
        long platformAbsorbedCostMicros,
        long totalTokens,
        int unpricedRows,
        List<SceneCost> byScene,
        List<BearerCost> byCostBearer) {

    /** 按场景聚合分项。 */
    public record SceneCost(String sceneCode, long totalTokens, long amountMicros) {
    }

    /** 按成本承担主体聚合分项。 */
    public record BearerCost(String costBearerType, String costBearerId, long totalTokens, long amountMicros) {
    }
}
