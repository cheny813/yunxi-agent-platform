package io.yunxi.runtime.tenant;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 本地开发模式身份解析实现：从裸头读取身份（不做验签）。
 *
 * <p><strong>仅用于 {@code yunxi.identity.mode=dev}</strong>——裸头零摩擦语义，不新增信任面。
 * 生产模式由 {@link JwtIdentityResolver} 取代本实现，经 {@code yunxi.identity.mode} 单点装配。</p>
 *
 * <p>头名大小写不敏感（RFC 7230 + 嵌入式容器小写化，与 {@link HeaderTenantResolver} 同口径）；
 * tenantId / userId 缺失返回 empty（不猜），appId 缺失用空串占位（本地开发模式不提供应用身份）。</p>
 */
public final class HeaderIdentityResolver implements TenantIdentityResolver {

    /** 租户标识头名。 */
    public static final String HEADER_TENANT_ID = "X-Tenant-Id";
    /** 用户标识头名。 */
    public static final String HEADER_USER_ID = "X-Yunxi-User";
    /** 应用标识头名。 */
    public static final String HEADER_APP_ID = "X-Yunxi-App-Id";
    /** 机构 scope 头名（dev 模式）。 */
    public static final String HEADER_ORG_ID = "X-Yunxi-Org";
    /** 站点 scope 头名（dev 模式）。 */
    public static final String HEADER_SITE_ID = "X-Yunxi-Site";

    /** 从请求头解析完整身份；tenantId / userId 缺失时返回 empty。 */
    @Override
    public Optional<CallIdentity> resolve(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return Optional.empty();
        }
        String tenantId = find(headers, HEADER_TENANT_ID);
        String userId = find(headers, HEADER_USER_ID);
        if (tenantId == null || tenantId.isBlank() || userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        String appId = find(headers, HEADER_APP_ID);
        String orgId = find(headers, HEADER_ORG_ID);
        String siteId = find(headers, HEADER_SITE_ID);
        return Optional.of(new CallIdentity(tenantId, userId, appId == null ? "" : appId,
                orgId == null ? "" : orgId, siteId == null ? "" : siteId));
    }

    /** 大小写不敏感地查找请求头值；未找到返回 null。 */
    private static String find(Map<String, String> headers, String name) {
        String target = name.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(target)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
