package io.yunxi.app;

import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;

/** Durable 命名空间解析：与平台既有租户回落语义保持同一口径。 */
public final class DurableTenantResolver {

    private DurableTenantResolver() {}

    /** 多租户开启且入站已解析租户时取租户 id，否则取配置声明的默认租户。 */
    public static String resolve(AgentCommand command, TenantConfig tenantConfig) {
        return resolve(command.invocation(), tenantConfig);
    }

    /** 协议入口在构造命令前复用同一租户解析口径，避免判流与执行两条路径分叉。 */
    public static String resolve(InvocationContext invocation, TenantConfig tenantConfig) {
        if (tenantConfig.enabled()
                && invocation != null
                && invocation.tenantId() != null
                && !invocation.tenantId().isBlank()) {
            return invocation.tenantId();
        }
        return tenantConfig.defaultTenant();
    }
}
