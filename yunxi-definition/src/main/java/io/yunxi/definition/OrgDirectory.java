package io.yunxi.definition;

/**
 * 机构目录条目（管理端维护的权威机构元数据）。
 *
 * <p>回答"机构是什么 / 在哪一层"，与观测表（"谁调用过"）职责不重叠。{@code nature} 是机构性质
 * （如养老机构 / 助餐点），纯展示分组元数据，框架与运行时不读取；{@code parentOrgId} 表达层级，
 * 同一租户内成树，叶子下挂用户。displayName 为权威显示名，可覆盖第三方自报的展示名。
 */
public record OrgDirectory(
        /** 归属租户。 */
        String tenantId,
        /** 机构唯一标识（对应验签 org claim / 自报 org）。 */
        String orgId,
        /** 父机构标识；空串表示顶层机构。 */
        String parentOrgId,
        /** 机构性质（展示用，如养老机构 / 助餐点）。 */
        String nature,
        /** 权威显示名。 */
        String displayName,
        /** 最近更新时刻（定宽 ISO-8601）。 */
        String updatedAt) {

    /** 构造校验与可选字段 null 归一。 */
    public OrgDirectory {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (orgId == null || orgId.isBlank()) {
            throw new IllegalArgumentException("orgId must not be blank");
        }
        if (orgId.equals(parentOrgId)) {
            throw new IllegalArgumentException("org cannot be its own parent");
        }
        parentOrgId = parentOrgId == null ? "" : parentOrgId;
        nature = nature == null ? "" : nature;
        displayName = displayName == null ? "" : displayName;
        updatedAt = updatedAt == null ? "" : updatedAt;
    }
}
