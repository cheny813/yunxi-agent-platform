package io.yunxi.app.billing;

/** 受治理模型调用入口配置：平台运营租户锚点、平台成本价目主体与默认超时/token 参数。 */
public record GovernedModelConfig(
        String platformTenantId,
        String platformPriceTenantId,
        long defaultTimeoutSeconds,
        int defaultMaxTokens) {

    public GovernedModelConfig {
        platformTenantId = platformTenantId == null || platformTenantId.isBlank()
                ? "yunxi-platform" : platformTenantId.trim();
        platformPriceTenantId = platformPriceTenantId == null || platformPriceTenantId.isBlank()
                ? platformTenantId : platformPriceTenantId.trim();
        defaultTimeoutSeconds = defaultTimeoutSeconds <= 0 ? 45L : defaultTimeoutSeconds;
        defaultMaxTokens = defaultMaxTokens <= 0 ? 2048 : defaultMaxTokens;
    }
}
