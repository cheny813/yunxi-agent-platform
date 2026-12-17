package io.yunxi.definition;

import java.util.Optional;

/**
 * 用户级配额覆盖（管理端可写的治理配置，ConfigCenter 持久化）。
 *
 * <p>同一租户下的多个使用者（如养老机构 / 助餐点 / 独立家庭）各自受租户配额约束之外，
 * 可按用户再设每日 token / 金额上限，防止单个用户过度占用租户总量。userId 取自入站身份链
 * （{@code InvocationContext.userId()}，渠道身份归一或认证解析产出）；未绑定用户的调用
 * 不受用户级配额约束（无身份可归因，fail-open）。金额以微元（1e-6 元）为单位，口径同
 * {@link TenantQuotaConfig}。
 */
public record UserQuotaConfig(
        /** 归属租户。 */
        String tenantId,
        /** 被限额的平台统一用户标识。 */
        String userId,
        /** 每日 token 上限（input+output 累计）；null 表示不限额。 */
        Long dailyTokenLimit,
        /** 每日金额上限（微元，强限额预留-结算）；null 表示不限额。 */
        Long dailyCostLimit) {

    /** 构造校验：tenantId 与 userId 必填。 */
    public UserQuotaConfig {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
    }

    /** ConfigCenter 条目键（kind 内唯一：租户 + 用户）。 */
    public String itemId() {
        return tenantId + ":" + userId;
    }

    /** 归一为运行时生效配额；dailyTokenLimit 为空表示不限额，返回 empty。 */
    public Optional<Long> effectiveDailyTokenLimit() {
        return dailyTokenLimit == null ? Optional.empty() : Optional.of(dailyTokenLimit);
    }

    /** 归一为运行时生效配额；dailyCostLimit 为空表示不限额，返回 empty。 */
    public Optional<Long> effectiveDailyCostLimit() {
        return dailyCostLimit == null ? Optional.empty() : Optional.of(dailyCostLimit);
    }
}
