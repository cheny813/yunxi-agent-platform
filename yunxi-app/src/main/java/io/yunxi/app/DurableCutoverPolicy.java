package io.yunxi.app;

import java.util.Set;

/** Durable 租户级灰度策略：切换单位是租户，不是请求或协议。 */
public record DurableCutoverPolicy(boolean allTenants, Set<String> tenantIds) {

    public DurableCutoverPolicy {
        tenantIds = tenantIds == null ? Set.of() : Set.copyOf(tenantIds);
    }

    /** 该租户是否已切换到 Durable 执行内核。 */
    public boolean matches(String tenantId) {
        return allTenants || (tenantId != null && tenantIds.contains(tenantId));
    }
}
