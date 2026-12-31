package io.yunxi.definition;

/**
 * 用量账本行（计费与成本核算唯一真相源的一次模型调用记录）。
 *
 * <p>append-only；每行代表一次模型调用记录，可计费 token = input + output（缓存/推理/工具 token
 * 是框架 {@code ChatUsage} 的子集，不重复计入）。时刻为定宽 ISO-8601 字符串（字典序=时间序）。
 * 归属维度中 {@code tenantId} 表示业务上下文归属租户（平台纯后台任务落平台运营租户锚点）；
 * 成本承担者与是否进入客户账单分别由 {@code costBearerType/costBearerId} 与 {@code chargeMode} 表达。</p>
 */
public record UsageRecord(
        /** 业务归属租户；无业务租户的纯平台任务使用平台运营租户锚点 ID。 */
        String tenantId,
        /** 调用入口应用（无归属为空串；仅对账展示，不参与价目键）。 */
        String appId,
        /** 机构 scope（无归属为空串）。 */
        String orgId,
        /** 行政区划 scope（通用归属维度，无归属为空串）。 */
        String regionId,
        /** 站点 scope（无归属为空串）。 */
        String siteId,
        /** 触发用户或员工标识（系统任务可为空串）。 */
        String userId,
        /** 实际执行本调用的框架模型 id（无路由决策为空串）。 */
        String modelId,
        /** 请求内容摘要（入口末条带文本消息截断，供对账定位；无文本为空串）。 */
        String requestPreview,
        /** 输入 token 数。 */
        long inputTokens,
        /** 输出 token 数。 */
        long outputTokens,
        /** 发生时刻（定宽 ISO-8601）。 */
        String occurredAt,
        /** 链路追踪标识。 */
        String traceId,
        /** 框架回复标识（可选，仅追溯）。 */
        String replyId,
        /** 触发者类型。 */
        ActorType actorType,
        /** AI 业务场景码。 */
        String sceneCode,
        /** 成本承担主体类型。 */
        CostBearerType costBearerType,
        /** 成本承担主体 ID。 */
        String costBearerId,
        /** 计费模式（客户可计费或平台自耗）。 */
        ChargeMode chargeMode) {

    /** 构造校验与默认值归一：tenantId 与 occurredAt 必填。 */
    public UsageRecord {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (occurredAt == null || occurredAt.isBlank()) {
            throw new IllegalArgumentException("occurredAt must not be blank");
        }
        appId = appId == null ? "" : appId;
        orgId = orgId == null ? "" : orgId;
        regionId = regionId == null ? "" : regionId;
        siteId = siteId == null ? "" : siteId;
        userId = userId == null ? "" : userId;
        modelId = modelId == null ? "" : modelId;
        requestPreview = requestPreview == null ? "" : requestPreview;
        traceId = traceId == null ? "" : traceId;
        replyId = replyId == null ? "" : replyId;
        actorType = actorType == null ? ActorType.END_USER : actorType;
        sceneCode = sceneCode == null || sceneCode.isBlank() ? AiScenes.AGENT_CHAT : sceneCode;
        costBearerType = costBearerType == null ? CostBearerType.TENANT : costBearerType;
        chargeMode = chargeMode == null ? ChargeMode.CUSTOMER_BILLABLE : chargeMode;
        if (costBearerId == null || costBearerId.isBlank()) {
            costBearerId = switch (costBearerType) {
                case TENANT -> tenantId;
                case PLATFORM -> "platform";
                case ORG -> orgId;
            };
        }
    }

    /** 兼容旧调用：无归因参数时按租户承担、AGENT_CHAT、客户可计费默认。 */
    public UsageRecord(String tenantId, String appId, String orgId, String regionId, String siteId,
            String userId, String modelId, String requestPreview, long inputTokens, long outputTokens,
            String occurredAt, String traceId, String replyId) {
        this(tenantId, appId, orgId, regionId, siteId, userId, modelId, requestPreview,
                inputTokens, outputTokens, occurredAt, traceId, replyId, null, null, null, null, null);
    }

    /** 兼容旧调用：无行政区划与归因字段时 region_id 落空串、使用默认客户归因。 */
    public UsageRecord(String tenantId, String appId, String orgId, String siteId, String userId,
            String modelId, String requestPreview, long inputTokens, long outputTokens,
            String occurredAt, String traceId, String replyId) {
        this(tenantId, appId, orgId, "", siteId, userId, modelId, requestPreview,
                inputTokens, outputTokens, occurredAt, traceId, replyId, null, null, null, null, null);
    }

    /** 可计费 token 总量：input + output。 */
    public long billableTokens() {
        return inputTokens + outputTokens;
    }
}
