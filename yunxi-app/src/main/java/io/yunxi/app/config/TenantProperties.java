package io.yunxi.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 多租户轴配置。
 *
 * <p>默认 {@code enabled=false}：装饰器 pass-through，不改写键、不过滤请求。
 * 启用后按解析出的租户写入键空间，未解析到租户时回落 {@code defaultTenant}。
 */
@ConfigurationProperties(prefix = "yunxi.tenant")
public class TenantProperties {

    /** 是否启用多租户键空间隔离。 */
    private boolean enabled = false;

    /** 未解析到租户时的回落租户（单租户回落使用的默认命名空间）。 */
    private String defaultTenant = "default";

    /** 承载租户标识的入站 HTTP 头名（由 {@code HeaderTenantResolver} 读取）。 */
    private String headerName = "X-Tenant-Id";

    /** 是否启用多租户键空间隔离。 */
    public boolean isEnabled() {
        return enabled;
    }

    /** 设置是否启用多租户隔离。 */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** 返回回落租户名。 */
    public String getDefaultTenant() {
        return defaultTenant;
    }

    /** 设置回落租户名。 */
    public void setDefaultTenant(String defaultTenant) {
        this.defaultTenant = defaultTenant;
    }

    /** 返回承载租户标识的 HTTP 头名。 */
    public String getHeaderName() {
        return headerName;
    }

    /** 设置承载租户标识的 HTTP 头名。 */
    public void setHeaderName(String headerName) {
        this.headerName = headerName;
    }
}
