package io.yunxi.runtime.tenant;

import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * 调用身份值对象：一次入站请求"谁在调用"的完整身份。
 *
 * <p>与 {@link TenantResolver}（只解析 tenantId 的纯函数）分层：本对象是身份抽象的载体，
 * 由 {@link TenantIdentityResolver} 从入站头解析。三个字段对应三类身份：
 * <ul>
 *   <li>{@code tenantId}——租户（机构），决定数据隔离键空间；</li>
 *   <li>{@code userId}——终端用户，由 IdP JWT 的 {@code sub} 提供；</li>
 *   <li>{@code appId}——调用方应用，由 JWT 的 {@code azp} 提供；本地开发裸头无此值时为空串占位。</li>
 * </ul>
 *
 * <p>本对象同时是认证过滤器落定的 SecurityContext principal。实现
 * {@link AuthenticatedPrincipal} 使 {@code Authentication.getName()} 返回 {@code userId}
 * 本体——若保持裸 record，Spring Security 对非 {@code Principal} 的 principal 会回退
 * {@code toString()}，所有经主体名消费身份的路径（协议 userId 归一、管理端审计 operator）
 * 都会拿到 record 字符串而非真实用户。userId 缺失时主体名为 {@code null}，消费方按
 * 「无有效认证主体」降级。</p>
 */
public record CallIdentity(
        /** 租户标识，决定数据隔离键空间。 */
        String tenantId,
        /** 终端用户标识，来自 IdP JWT 的 sub。 */
        String userId,
        /** 调用方应用标识，来自 JWT 的 azp；本地开发裸头无此值时为空串。 */
        String appId,
        /** 机构 scope，来自 IdP JWT 的 org_id；无机构归属时为空串。 */
        String orgId,
        /** 站点 scope，来自 IdP JWT 的 site_id；无站点归属时为空串。 */
        String siteId) implements AuthenticatedPrincipal {

    /** 兼容既有三参构造：无 org/site scope 时为空串占位，行为与本扩展之前一致。 */
    public CallIdentity(String tenantId, String userId, String appId) {
        this(tenantId, userId, appId, "", "");
    }

    /** 规范化：org/site 为 null 时归一为空串（claim 缺失等价于无 scope）。 */
    public CallIdentity {
        orgId = orgId == null ? "" : orgId;
        siteId = siteId == null ? "" : siteId;
    }

    /** 已认证主体名：即终端用户标识 {@code userId}（缺失时为 {@code null}）。 */
    @Override
    public String getName() {
        return userId;
    }
}
