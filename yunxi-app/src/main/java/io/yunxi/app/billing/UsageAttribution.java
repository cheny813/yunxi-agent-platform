package io.yunxi.app.billing;

import io.yunxi.definition.ActorType;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;

/** 一次模型调用经服务端归因策略裁定后的账本归属结果（orgId 为统一解析后的机构上下文，可空串）。 */
public record UsageAttribution(
        String tenantId,
        ActorType actorType,
        String sceneCode,
        CostBearerType costBearerType,
        String costBearerId,
        ChargeMode chargeMode,
        String orgId) {
}
