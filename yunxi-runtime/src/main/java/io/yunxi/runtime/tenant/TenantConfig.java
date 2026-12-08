package io.yunxi.runtime.tenant;

/**
 * 多租户轴配置。
 *
 * <p>默认 {@code enabled=false} → 装饰器 pass-through（不改写任何键、不过滤）。
 * 启用后由 {@code defaultTenant} 承载「未解析到租户」时的单租户回落。
 *
 * <p>键空间隔离而非实体字段散落：租户维度只经 {@link TenantContext} 在键计算时读取，业务处不出现 tenant 字段。
 */
public record TenantConfig(
        /** 是否启用租户隔离：false 时装饰器完全透传，true 时按租户前缀改写键空间。 */
        boolean enabled,
        /** 未解析到租户时回落使用的默认租户标识。 */
        String defaultTenant) {

    /** 默认关闭：装饰器完全透传，不改写任何键。 */
    public static final TenantConfig DISABLED = new TenantConfig(false, "default");

    /** 紧凑构造器：defaultTenant 为 null 或空白时归一为 "default"。 */
    public TenantConfig {
        if (defaultTenant == null || defaultTenant.isBlank()) {
            defaultTenant = "default";
        }
    }
}
