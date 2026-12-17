package io.yunxi.definition;

/**
 * 机构聚合配额（管理端可写的治理配置，ConfigCenter 持久化）。
 *
 * <p>机构是租户内的 scope，不是新租户。机构配额是「该机构下所有用户之和的上限」：运行时
 * 同一机构的所有用户 token / 请求 / 金额增量累加到同一个机构桶（键含 tenantId + orgId，
 * 不含 userId）。所有限额字段均可为 {@code null}（未设置）；任一字段设置即参与闸门判定，
 * 全部为空时该机构不限额。金额以微元（1e-6 元）为单位，口径同 {@link TenantQuotaConfig}。
 *
 * <p>唯一权威存储是 ConfigCenter（Web 管理端经 {@code /v1/admin/quota/orgs/**} 写入，经 ConfigCenter
 * 落 PostgreSQL 并跨实例失效广播）；本 record 只有一条覆盖来源，不与出厂默认合并。
 */
public record OrgQuotaConfig(
        /** 归属租户。 */
        String tenantId,
        /** 机构 scope 标识（来自 IdP JWT 的 org_id）。 */
        String orgId,
        /** 每日请求数上限（机构下所有用户之和）；null 表示不限额。 */
        Long dailyRequestLimit,
        /** 每日 token 上限（input+output 累计，机构下所有用户之和）；null 表示不限额。 */
        Long dailyTokenLimit,
        /** 每日金额上限（微元，强限额预留-结算，机构下所有用户之和）；null 表示不限额。 */
        Long dailyCostLimit) {

    /** 构造校验：tenantId 与 orgId 必填。 */
    public OrgQuotaConfig {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (orgId == null || orgId.isBlank()) {
            throw new IllegalArgumentException("orgId must not be blank");
        }
    }

    /** ConfigCenter 条目键（kind 内唯一：租户 + 机构）。 */
    public String itemId() {
        return tenantId + ":" + orgId;
    }

    /** 是否至少配置了一个限额维度。 */
    public boolean hasAnyLimit() {
        return dailyRequestLimit != null || dailyTokenLimit != null || dailyCostLimit != null;
    }
}
