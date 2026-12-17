package io.yunxi.definition;

/**
 * 用量账本行（计费唯一真相源的一次模型调用记录）。
 *
 * <p>由独立常驻中间件在 {@code ModelCallEndEvent} 上落库，append-only；可计费 token =
 * input + output（缓存/推理/工具 token 是框架 {@code ChatUsage} 的子集，不重复计入）。
 * 时刻为定宽 ISO-8601 字符串（字典序=时间序），供价目区间命中与账期查询。
 * 模型维度记录本次调用实际路由决策的逻辑模型 id（与模型目录同一命名空间，空串表示无路由决策），
 * 价目按「模型 × token 类别」精确命中后回退租户默认价。
 */
public record UsageRecord(
        /** 归属租户；匿名调用不落账本。 */
        String tenantId,
        /** 调用入口应用（无归属为空串；仅对账展示，不参与价目键）。 */
        String appId,
        /** 机构 scope（无归属为空串）。 */
        String orgId,
        /** 站点 scope（无归属为空串）。 */
        String siteId,
        /** 终端用户（无归属为空串）。 */
        String userId,
        /** 实际执行本调用的逻辑模型 id（无路由决策为空串）。 */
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
        String replyId) {

    /** 构造校验：tenantId 与 occurredAt 必填；其余字段 null 归一为空串。 */
    public UsageRecord {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (occurredAt == null || occurredAt.isBlank()) {
            throw new IllegalArgumentException("occurredAt must not be blank");
        }
        appId = appId == null ? "" : appId;
        orgId = orgId == null ? "" : orgId;
        siteId = siteId == null ? "" : siteId;
        userId = userId == null ? "" : userId;
        modelId = modelId == null ? "" : modelId;
        requestPreview = requestPreview == null ? "" : requestPreview;
        traceId = traceId == null ? "" : traceId;
        replyId = replyId == null ? "" : replyId;
    }

    /** 可计费 token 总量：input + output。 */
    public long billableTokens() {
        return inputTokens + outputTokens;
    }
}
