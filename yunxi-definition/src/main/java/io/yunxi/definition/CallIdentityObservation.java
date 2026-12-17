package io.yunxi.definition;

/**
 * 一次调用的观测身份（"哪些身份调用过平台"的事实行，append 去重后 upsert）。
 *
 * <p>与 {@code UsageRecord}（计费唯一真相源）职责不同：本记录只用于管理端候选下拉与身份溯源，
 * 不参与配额桶键、账本归因或金额计算。机构名 / 用户名为第三方自报展示值，未经验签，仅作展示。
 */
public record CallIdentityObservation(
        /** 归属租户。 */
        String tenantId,
        /** 调用方应用标识。 */
        String appId,
        /** 机构 scope（验签 org 为空时取第三方自报 org；无机构为空串）。 */
        String orgId,
        /** 站点 scope（无归属为空串）。 */
        String siteId,
        /** 终端用户标识（无归属为空串）。 */
        String userId,
        /** 自报机构展示名（第三方上送，未验证；无则空串）。 */
        String orgName,
        /** 自报用户展示名（第三方上送，未验证；无则空串）。 */
        String userName,
        /** 首次观测时刻（定宽 ISO-8601）。 */
        String firstSeenAt,
        /** 最近观测时刻（定宽 ISO-8601）。 */
        String lastSeenAt) {

    /** 构造校验与 scope 字段 null 归一；tenantId 与时间戳必填。 */
    public CallIdentityObservation {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (firstSeenAt == null || firstSeenAt.isBlank() || lastSeenAt == null || lastSeenAt.isBlank()) {
            throw new IllegalArgumentException("seen timestamps must not be blank");
        }
        appId = appId == null ? "" : appId;
        orgId = orgId == null ? "" : orgId;
        siteId = siteId == null ? "" : siteId;
        userId = userId == null ? "" : userId;
        orgName = orgName == null ? "" : orgName;
        userName = userName == null ? "" : userName;
    }

    /** 仅含时间 / 身份键的简洁构造：自报名为空，两个时间戳取同一值。 */
    public CallIdentityObservation(String tenantId, String appId, String orgId, String siteId,
            String userId, String seenAt) {
        this(tenantId, appId, orgId, siteId, userId, "", "", seenAt, seenAt);
    }
}
